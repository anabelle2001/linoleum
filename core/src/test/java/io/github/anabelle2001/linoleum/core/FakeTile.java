package io.github.anabelle2001.linoleum.core;

import static io.github.anabelle2001.linoleum.core.Bytes.unhex;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;

/**
 * A minimal simulated tile that speaks the tile side of the protocol, using the
 * same formulas as docs/protocol.md. It checks every MIC we send, so it catches
 * framing and counter mistakes; it cannot prove the formulas match real hardware.
 */
final class FakeTile {
    private final byte[] authKey;
    private final byte[] features; // feat0..2 + feat3
    private byte[] token;
    private byte[] randA;
    private byte[] sessionKey;
    private final int cid = 2;
    private long nonceA, nonceT;
    byte[] lastCommand;
    boolean rejectSongMap, rejectTcu;

    FakeTile(byte[] authKey, byte[] features) {
        this.authKey = authKey;
        this.features = features;
    }

    /** Deliver writes to the tile and its responses back to the session until quiet. */
    List<TileEvent> run(TileSession s, List<TileEvent> initial) {
        List<TileEvent> all = new ArrayList<>(initial);
        Deque<TileEvent> queue = new ArrayDeque<>(initial);
        while (!queue.isEmpty()) {
            TileEvent e = queue.poll();
            if (!(e instanceof TileEvent.Write)) continue;
            for (byte[] reply : handle(((TileEvent.Write) e).bytes)) {
                List<TileEvent> evs = s.receive(reply);
                all.addAll(evs);
                queue.addAll(evs);
            }
        }
        return all;
    }

    byte[] channelFrame(byte[] msg) {
        nonceT++;
        return Bytes.concat(cid, msg, TileCrypto.mic(sessionKey, nonceT, TileCrypto.TILE_TO_APP, msg));
    }

    private byte[] pre(int rsp, byte[] body) {
        return Bytes.concat(0, token, rsp, body);
    }

    private List<byte[]> handle(byte[] w) {
        if (w.length > TileGatt.MAX_WRITE) throw new AssertionError("write longer than 20 bytes");
        if (w[0] == 0) {
            token = Bytes.slice(w, 1, 5);
            int cmd = Bytes.u8(w[5]);
            byte[] body = Bytes.slice(w, 6, w.length);
            switch (cmd) {
                case 0x13: // TDI
                    switch (body[0]) {
                        case 1: return List.of(pre(0x14, unhex("010f")));
                        case 2: return List.of(pre(0x14, unhex("02828dbbbe3725f7c6")));
                        case 3: return List.of(pre(0x14, Bytes.concat(3, "61.04.22.0".getBytes())));
                        case 4: return List.of(pre(0x14, Bytes.concat(4, "TILE 45.00".getBytes())));
                        default: return List.of(pre(0x14, Bytes.concat(5, "39.03".getBytes())));
                    }
                case 0x14: { // AUTHENTICATE
                    randA = body;
                    byte[] randT = unhex("40414243444546474849");
                    return List.of(pre(0x15, Bytes.concat(randT, TileCrypto.expectedSres(authKey, randA, randT))));
                }
                case 0x10: { // OPEN_CHANNEL
                    if (!Arrays.equals(body, randA)) throw new AssertionError("randA changed");
                    byte[] channelRand = unhex("303132333435363738393a3b3c");
                    sessionKey = TileCrypto.sessionKey(authKey, randA, channelRand, cid, token);
                    return List.of(pre(0x12, Bytes.concat(cid, channelRand)));
                }
                default:
                    throw new AssertionError("unexpected connectionless cmd " + cmd);
            }
        }
        if (Bytes.u8(w[0]) != cid) throw new AssertionError("wrong cid");
        byte[] msg = Bytes.slice(w, 1, w.length - 4);
        byte[] mic = Bytes.slice(w, w.length - 4, w.length);
        nonceA++;
        if (!Arrays.equals(mic, TileCrypto.mic(sessionKey, nonceA, TileCrypto.APP_TO_TILE, msg))) {
            // Real tiles close the channel with reason 1 (MIC failure).
            return List.of(channelFrame(unhex("1301")));
        }
        lastCommand = msg;
        int cmd = Bytes.u8(msg[0]);
        switch (cmd) {
            case 0x12: // READY -> mps, feat0..2, nonceB, feat3
                return List.of(channelFrame(Bytes.concat(1, 0x0e, Bytes.slice(features, 0, 3), new byte[4],
                        Bytes.slice(features, 3, features.length))));
            case 0x0A: return List.of(channelFrame(unhex("0c02aaaa")), channelFrame(unhex("0c01bbbb")));
            case 0x07: return List.of(channelFrame(unhex("0902800c")));
            case 0x0C:
                // TOA_RSP_ERROR "unsupported" when rejecting, as real tiles do for unknown requests.
                return List.of(channelFrame(rejectTcu ? unhex("0502") : unhex("0e032001300104005802")));
            case 0x04: return List.of(channelFrame(unhex("06010c552332")));
            case 0x05:
                switch (msg[1]) {
                    case 0x06: return List.of(channelFrame(rejectSongMap ? unhex("072001") : unhex("070701")));
                    case 0x02: return List.of(channelFrame(unhex("0702")));
                    case 0x03: return List.of(channelFrame(unhex("0703")));
                    default: return List.of();
                }
            default:
                return List.of(); // TIME, TKA reply, PPM: no answer needed
        }
    }
}
