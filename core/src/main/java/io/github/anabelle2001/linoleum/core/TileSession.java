package io.github.anabelle2001.linoleum.core;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.LongSupplier;

/**
 * Transport-independent state machine for one connection to one tile.
 *
 * <p>The platform code (BlueZ on desktop, BluetoothGatt on Android) connects,
 * enables notifications on {@link TileGatt#MEP_RESPONSE}, then calls {@link
 * #start()} and feeds every notification to {@link #receive(byte[])}. Each
 * call returns events: {@link TileEvent.Write} must be written to {@link
 * TileGatt#MEP_COMMAND} in order; the rest are for the UI.
 *
 * <p>The handshake order mirrors the official app as recorded by node-tile and
 * tile-wear (both MIT licensed); see docs/protocol.md. Not thread-safe: call it
 * from one thread.
 */
public final class TileSession {

    public enum State { NEW, INFO, AUTH, CHANNEL, SETUP, READY, FAILED }

    /** Ring loudness, as accepted by the SONG/PLAY command. */
    public enum Strength {
        LOW(1), MEDIUM(2), HIGH(3);
        final int value;

        Strength(int value) {
            this.value = value;
        }
    }

    // TOA commands (app -> tile)
    static final int CMD_TDT = 0x04, CMD_SONG = 0x05, CMD_PPM = 0x06, CMD_ADV_INT = 0x07, CMD_TKA = 0x08,
            CMD_TDG = 0x0A, CMD_TCU = 0x0C, CMD_TIME = 0x0D, CMD_TFC = 0x0F, CMD_OPEN_CHANNEL = 0x10,
            CMD_READY = 0x12, CMD_TDI = 0x13, CMD_AUTHENTICATE = 0x14;
    // TOA responses (tile -> app)
    static final int RSP_READY = 0x01, RSP_ERROR = 0x05, RSP_TDT = 0x06, RSP_SONG = 0x07, RSP_ADV_INT = 0x09,
            RSP_TKA = 0x0A, RSP_TDG = 0x0C, RSP_TCU = 0x0E, RSP_TFC = 0x11, RSP_OPEN_CHANNEL = 0x12,
            RSP_CLOSE_CHANNEL = 0x13, RSP_TDI = 0x14, RSP_AUTHENTICATE = 0x15, RSP_ASSOCIATE = 0x1B;

    static final int TDI_AVAILABLE = 1, TDI_TILE_ID = 2, TDI_FIRMWARE = 3, TDI_MODEL = 4, TDI_HARDWARE = 5;
    static final int SONG_PLAY = 0x02, SONG_STOP = 0x03, SONG_READ_MAP = 0x06, SONG_FIND = 0x01;
    static final int CLIENT_MAX_PAYLOAD = 0x13;
    static final long TILE_EPOCH = 1_451_606_400L; // 2016-01-01T00:00:00Z

    private static final int[] FEAT_TDT = {0, 2}, FEAT_PPM = {0, 4}, FEAT_ADV_INT = {0, 5},
            FEAT_TDG = {1, 2}, FEAT_TCU = {1, 4}, FEAT_TIME = {1, 5}, FEAT_TFC = {2, 0}, FEAT_TPS = {2, 1},
            FEAT_TSD = {3, 1};

    private final byte[] authKey;
    private final byte[] tdtConfig;
    private final byte[] randA;
    private final byte[] token;
    private final LongSupplier unixSeconds;

    private State state = State.NEW;
    private int tdiAvailable;
    private int tdiRequest = TDI_AVAILABLE;
    private String tileId, firmware, model, hardware;
    private int cid = -1;
    private byte[] sessionKey;
    private byte[] features = new byte[0];
    private long nonceA, nonceT;
    private boolean awaitingSongMap, setupDone, peerVerified;

    /**
     * @param authKey the tile's 16-byte auth key
     * @param tdtConfig optional button configuration from Tile's cloud (may be null)
     */
    public TileSession(byte[] authKey, byte[] tdtConfig) {
        this(authKey, tdtConfig, random(14), random(4), () -> System.currentTimeMillis() / 1000);
    }

    /** For tests: fixed nonces and clock. */
    public TileSession(byte[] authKey, byte[] tdtConfig, byte[] randA, byte[] token, LongSupplier unixSeconds) {
        if (authKey.length != TileCrypto.AUTH_KEY_LENGTH) throw new IllegalArgumentException("auth key must be 16 bytes");
        if (randA.length != 14) throw new IllegalArgumentException("randA must be 14 bytes");
        if (token.length != 4) throw new IllegalArgumentException("token must be 4 bytes");
        this.authKey = authKey.clone();
        this.tdtConfig = tdtConfig == null ? null : tdtConfig.clone();
        this.randA = randA.clone();
        this.token = token.clone();
        this.unixSeconds = unixSeconds;
    }

    public State state() {
        return state;
    }

    /** The tile ID the tile reported about itself, once known (16 hex chars). */
    public String tileId() {
        return tileId;
    }

    /** First message(s) to send once notifications are enabled. */
    public List<TileEvent> start() {
        if (state != State.NEW) throw new IllegalStateException("already started");
        state = State.INFO;
        return List.of(new TileEvent.Progress("Reading tile information"),
                new TileEvent.Write(preAuth(CMD_TDI, new byte[] {TDI_AVAILABLE})));
    }

    /** Handle one notification from {@link TileGatt#MEP_RESPONSE}. */
    public List<TileEvent> receive(byte[] packet) {
        if (packet == null || packet.length == 0 || state == State.FAILED) return List.of();
        try {
            int first = Bytes.u8(packet[0]);
            if (first == 0) return connectionless(packet);
            if (first == cid) return channel(packet);
            return List.of(); // broadcast channel or someone else's
        } catch (RuntimeException e) {
            return fail("Protocol error: " + e.getMessage());
        }
    }

    /** Ring the tile. {@code seconds} is used only if the tile supports a duration. */
    public List<TileEvent> ring(Strength strength, int seconds) {
        requireReady();
        byte[] payload = supports(FEAT_TSD)
                ? new byte[] {SONG_PLAY, SONG_FIND, (byte) strength.value, (byte) Math.max(1, Math.min(seconds, 0xFD))}
                : new byte[] {SONG_PLAY, SONG_FIND, (byte) strength.value};
        return List.of(new TileEvent.Progress("Ringing"), new TileEvent.Write(send(CMD_SONG, payload)));
    }

    /** Stop ringing. */
    public List<TileEvent> stop() {
        requireReady();
        return List.of(new TileEvent.Write(send(CMD_SONG, new byte[] {SONG_STOP})));
    }

    // ---------------------------------------------------------------- connectionless

    private List<TileEvent> connectionless(byte[] p) {
        if (p.length < 6) return List.of();
        byte[] addressed = Bytes.slice(p, 1, 5);
        boolean broadcast = Arrays.equals(addressed, new byte[] {-1, -1, -1, -1});
        if (!Arrays.equals(addressed, token) && !broadcast) return List.of();
        int rsp = Bytes.u8(p[5]);
        byte[] body = Bytes.slice(p, 6, p.length);
        switch (rsp) {
            case RSP_TDI:
                return tdi(body);
            case RSP_AUTHENTICATE:
            case RSP_ASSOCIATE:
                return authenticated(body);
            case RSP_OPEN_CHANNEL:
                return channelOpened(body);
            case RSP_ERROR:
                return fail("Tile refused: " + errorText(body));
            default:
                return List.of();
        }
    }

    private List<TileEvent> tdi(byte[] body) {
        if (state != State.INFO || body.length == 0 || Bytes.u8(body[0]) != tdiRequest) return List.of();
        byte[] data = Bytes.slice(body, 1, body.length);
        switch (tdiRequest) {
            case TDI_AVAILABLE: tdiAvailable = data.length > 0 ? Bytes.u8(data[0]) : 0; break;
            case TDI_TILE_ID: tileId = Bytes.hex(data); break;
            case TDI_FIRMWARE: firmware = new String(data, StandardCharsets.UTF_8).trim(); break;
            case TDI_MODEL: model = new String(data, StandardCharsets.UTF_8).trim(); break;
            case TDI_HARDWARE: hardware = new String(data, StandardCharsets.UTF_8).trim(); break;
            default: break;
        }
        for (int next = tdiRequest + 1; next <= TDI_HARDWARE; next++) {
            if ((tdiAvailable & (1 << (next - TDI_TILE_ID))) != 0) {
                tdiRequest = next;
                return List.of(new TileEvent.Write(preAuth(CMD_TDI, new byte[] {(byte) next})));
            }
        }
        state = State.AUTH;
        return List.of(new TileEvent.Info(tileId, firmware, model, hardware),
                new TileEvent.Progress("Authenticating"),
                new TileEvent.Write(preAuth(CMD_AUTHENTICATE, randA)));
    }

    private List<TileEvent> authenticated(byte[] body) {
        if (body.length < 14) return fail("Short authentication response");
        byte[] randT = Bytes.slice(body, 0, 10);
        byte[] sresT = Bytes.slice(body, 10, 14);
        boolean ok = Arrays.equals(sresT, TileCrypto.expectedSres(authKey, randA, randT));
        state = State.AUTH;
        return List.of(new TileEvent.KeyCheck(ok),
                new TileEvent.Progress("Opening secure channel"),
                new TileEvent.Write(preAuth(CMD_OPEN_CHANNEL, randA)));
    }

    private List<TileEvent> channelOpened(byte[] body) {
        if (body.length < 2) return fail("Short channel-open response");
        cid = Bytes.u8(body[0]);
        byte[] channelRand = Bytes.slice(body, 1, body.length);
        sessionKey = TileCrypto.sessionKey(authKey, randA, channelRand, cid, token);
        state = State.CHANNEL;
        return List.of(new TileEvent.Write(send(CMD_READY, new byte[] {CLIENT_MAX_PAYLOAD})));
    }

    // ---------------------------------------------------------------- channel

    private List<TileEvent> channel(byte[] p) {
        if (p.length < 1 + 1 + TileCrypto.MIC_LENGTH) return fail("Short channel frame");
        byte[] msg = Bytes.slice(p, 1, p.length - TileCrypto.MIC_LENGTH);
        byte[] mic = Bytes.slice(p, p.length - TileCrypto.MIC_LENGTH, p.length);
        if (!Arrays.equals(mic, TileCrypto.mic(sessionKey, nonceT + 1, TileCrypto.TILE_TO_APP, msg))) {
            return fail(peerVerified
                    ? "Tile message failed its integrity check"
                    : "Tile's first secure message failed its integrity check: the auth key is probably wrong");
        }
        nonceT++;
        peerVerified = true;
        int rsp = Bytes.u8(msg[0]);
        byte[] body = Bytes.slice(msg, 1, msg.length);
        int sub = body.length > 0 ? Bytes.u8(body[0]) : -1;
        switch (rsp) {
            case RSP_READY: return ready(body);
            case RSP_TFC: return continueSetup();
            case RSP_TDG: return tdg(sub);
            case RSP_ADV_INT: return advInt(sub);
            case RSP_TCU: return sub == 0x03 || sub == 0x20 ? finishSetup() : List.of();
            case RSP_TKA: return sub == 0x03 ? List.of(new TileEvent.Write(send(CMD_TKA, new byte[] {0x03}))) : List.of();
            case RSP_SONG: return song(sub);
            case RSP_TDT: return tdt(body);
            case RSP_ERROR: return setupStepRejected("Tile reported: " + errorText(body));
            case RSP_CLOSE_CHANNEL: return fail("Tile closed the channel: " + closeReason(sub));
            default: return List.of();
        }
    }

    private List<TileEvent> ready(byte[] body) {
        if (body.length < 2) return fail("Short READY response");
        byte[] rest = Bytes.slice(body, 1, body.length); // skip tile's max payload size
        features = rest.length >= 7
                ? Bytes.concat(Bytes.slice(rest, 0, 3), Bytes.slice(rest, 7, rest.length))
                : rest;
        state = State.SETUP;
        if (supports(FEAT_TFC)) {
            return List.of(new TileEvent.Progress("Checking firmware"),
                    new TileEvent.Write(send(CMD_TFC, new byte[] {1, 1})));
        }
        return continueSetup();
    }

    private List<TileEvent> continueSetup() {
        if (supports(FEAT_TDG)) {
            return List.of(new TileEvent.Progress("Reading diagnostics"),
                    new TileEvent.Write(send(CMD_TDG, new byte[] {1})));
        }
        return supports(FEAT_TCU) ? tcu() : finishSetup();
    }

    private List<TileEvent> tdg(int sub) {
        if (sub == 0x20) return fail("Tile diagnostics request failed");
        if (sub != 0x01) return List.of(); // 0x02 = more pages follow
        List<TileEvent> out = new ArrayList<>();
        if (supports(FEAT_PPM)) out.add(new TileEvent.Write(send(CMD_PPM, new byte[] {2})));
        if (supports(FEAT_ADV_INT)) {
            out.add(new TileEvent.Write(send(CMD_ADV_INT, new byte[] {2})));
        } else if (supports(FEAT_TCU)) {
            out.addAll(tcu());
        } else {
            out.addAll(finishSetup());
        }
        return out;
    }

    private List<TileEvent> advInt(int sub) {
        if ((sub == 0x02 || sub == 0x03) && supports(FEAT_TCU)) return tcu();
        if (sub == 0x02 || sub == 0x03 || sub == 0x10 || sub == 0x11) return finishSetup();
        return List.of();
    }

    private List<TileEvent> tcu() {
        // Connection parameters the official app requests: min/max interval, latency, timeout.
        byte[] params = Bytes.concat(new byte[] {3}, Bytes.le16(288), Bytes.le16(304), Bytes.le16(4), Bytes.le16(600));
        return List.of(new TileEvent.Write(send(CMD_TCU, params)));
    }

    private List<TileEvent> finishSetup() {
        if (setupDone) return List.of();
        List<TileEvent> out = new ArrayList<>();
        if (supports(FEAT_TDT) && tdtConfig != null && tdtConfig.length >= 4) {
            out.add(new TileEvent.Write(send(CMD_TDT, Bytes.concat(new byte[] {1}, tdtConfig))));
        }
        if (supports(FEAT_TIME)) {
            long t = Math.max(0, unixSeconds.getAsLong() - TILE_EPOCH);
            out.add(new TileEvent.Write(send(CMD_TIME, Bytes.concat(new byte[] {3}, Bytes.le64(t)))));
        }
        if (supports(FEAT_TPS)) {
            awaitingSongMap = true;
            out.add(new TileEvent.Write(send(CMD_SONG, new byte[] {SONG_READ_MAP})));
        } else {
            out.addAll(becomeReady());
        }
        return out;
    }

    /**
     * The tile refused an optional setup step (diagnostics, connection parameters,
     * song map…). None of them is needed to ring, so carry on instead of stalling.
     */
    private List<TileEvent> setupStepRejected(String why) {
        List<TileEvent> out = new ArrayList<>();
        out.add(new TileEvent.Progress(why));
        if (state != State.SETUP) return out;
        if (awaitingSongMap) {
            awaitingSongMap = false;
            out.addAll(becomeReady());
        } else {
            out.addAll(finishSetup());
        }
        return out;
    }

    private List<TileEvent> becomeReady() {
        setupDone = true;
        state = State.READY;
        return List.of(TileEvent.Simple.AUTHENTICATED);
    }

    private List<TileEvent> song(int sub) {
        if (awaitingSongMap && sub == 0x07) {
            awaitingSongMap = false;
            return becomeReady();
        }
        switch (sub) {
            case SONG_PLAY: return List.of(TileEvent.Simple.RING_STARTED);
            case SONG_STOP: return List.of(TileEvent.Simple.RING_STOPPED);
            case 0x20:
                return state == State.SETUP
                        ? setupStepRejected("Tile rejected the song-map request")
                        : List.of(new TileEvent.Progress("Tile rejected the sound command"));
            default: return List.of();
        }
    }

    private List<TileEvent> tdt(byte[] body) {
        // 0x02 = button notification: 0x00 single press, 0x02 double press (node-tile).
        if (body.length >= 2 && Bytes.u8(body[0]) == 0x02) {
            int kind = Bytes.u8(body[1]);
            if (kind == 0x00) return List.of(TileEvent.Simple.SINGLE_PRESS);
            if (kind == 0x02) return List.of(TileEvent.Simple.DOUBLE_PRESS);
        }
        return List.of();
    }

    // ---------------------------------------------------------------- framing

    private byte[] preAuth(int cmd, byte[] data) {
        return Bytes.concat(0, token, cmd, data);
    }

    private byte[] send(int cmd, byte[] data) {
        if (sessionKey == null) throw new IllegalStateException("no secure channel");
        byte[] msg = Bytes.concat(cmd, data);
        nonceA++;
        return Bytes.concat(cid, msg, TileCrypto.mic(sessionKey, nonceA, TileCrypto.APP_TO_TILE, msg));
    }

    /** Feature bits from READY. Index quirk ({@code >2 -> +1}) matches the app per node-tile. */
    private boolean supports(int[] feature) {
        int index = feature[0] > 2 ? feature[0] + 1 : feature[0];
        return index < features.length && (features[index] & (1 << feature[1])) != 0;
    }

    private void requireReady() {
        if (state != State.READY) throw new IllegalStateException("tile is not authenticated (state " + state + ")");
    }

    private List<TileEvent> fail(String message) {
        state = State.FAILED;
        return List.of(new TileEvent.Failure(message));
    }

    static String errorText(byte[] body) {
        if (body.length == 0) return "unknown error";
        switch (Bytes.u8(body[0])) {
            case 1: return "security level not met";
            case 2: return "unsupported command";
            case 3: return "bad parameters";
            case 5: return "no channel";
            case 6: return "authorization required";
            case 7: return "service unavailable";
            default: return "error 0x" + Bytes.hex(Bytes.slice(body, 0, 1));
        }
    }

    static String closeReason(int reason) {
        switch (reason) {
            case 0: return "no error";
            case 1: return "integrity check failed (wrong auth key?)";
            case 2: return "keep-alive missing";
            case 3: return "broadcast integrity check failed";
            default: return "reason " + reason;
        }
    }

    private static byte[] random(int n) {
        byte[] b = new byte[n];
        new SecureRandom().nextBytes(b);
        return b;
    }
}
