package io.github.anabelle2001.linoleum.core;

import static io.github.anabelle2001.linoleum.core.Bytes.hex;
import static io.github.anabelle2001.linoleum.core.Bytes.unhex;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class TileSessionTest {
    static final byte[] KEY = TileCryptoTest.KEY;
    static final byte[] RAND_A = unhex("000102030405060708090a0b0c0d");
    static final byte[] TOKEN = unhex("aabbccdd");

    static List<String> writes(List<TileEvent> events) {
        List<String> out = new ArrayList<>();
        for (TileEvent e : events) if (e instanceof TileEvent.Write) out.add(hex(((TileEvent.Write) e).bytes));
        return out;
    }

    /**
     * The connectionless part of a real Tile Pro 2024 capture published by tile-wear
     * (MIT). These frames carry no MIC, so they can be checked without the owner's key.
     */
    @Test
    void preAuthMatchesRealTileProTrace() {
        TileSession s = new TileSession(KEY, null, RAND_A, TOKEN, () -> 0);
        assertEquals(List.of("00aabbccdd1301"), writes(s.start()));
        assertEquals(List.of("00aabbccdd1302"), writes(s.receive(unhex("00aabbccdd14010f"))));
        assertEquals(List.of("00aabbccdd1303"), writes(s.receive(unhex("00aabbccdd1402828dbbbe3725f7c6"))));
        assertEquals(List.of("00aabbccdd1304"), writes(s.receive(unhex("00aabbccdd140336312e30342e32322e30"))));
        assertEquals(List.of("00aabbccdd1305"), writes(s.receive(unhex("00aabbccdd140454494c452034352e3030"))));
        List<TileEvent> info = s.receive(unhex("00aabbccdd140533392e3033"));
        assertEquals(List.of("00aabbccdd14000102030405060708090a0b0c0d"), writes(info));
        TileEvent.Info i = (TileEvent.Info) info.get(0);
        assertEquals("828dbbbe3725f7c6", i.tileId);
        assertEquals("61.04.22.0", i.firmware);
        assertEquals("TILE 45.00", i.model);
        assertEquals("39.03", i.hardware);
        assertEquals(List.of("00aabbccdd10000102030405060708090a0b0c0d"),
                writes(s.receive(unhex("00aabbccdd1593a742bfee10e5943c9e6d484861"))));
        // Channel opened: cid 2, and we send READY with max payload 0x13 (MIC depends on the real key).
        List<String> ready = writes(s.receive(unhex("00aabbccdd1202f019d2b841eba8c1a987078146")));
        assertEquals(1, ready.size());
        assertTrue(ready.get(0).startsWith("021213"), ready.get(0));
        assertEquals(7, ready.get(0).length() / 2);
    }

    @Test
    void ignoresFramesForOtherClients() {
        TileSession s = new TileSession(KEY, null, RAND_A, TOKEN, () -> 0);
        s.start();
        assertEquals(List.of(), s.receive(unhex("0011223344140101")));
    }

    @Test
    void fullHandshakeRingAndStopAgainstSimulatedTile() {
        FakeTile tile = new FakeTile(KEY, unhex("2dde2213"));
        TileSession s = new TileSession(KEY, unhex("0c552332"), RAND_A, TOKEN, () -> 1_700_000_000L);
        List<TileEvent> all = tile.run(s, s.start());
        assertEquals(TileSession.State.READY, s.state(), all.toString());
        assertTrue(all.contains(TileEvent.Simple.AUTHENTICATED));
        assertTrue(all.stream().anyMatch(e -> e instanceof TileEvent.KeyCheck && ((TileEvent.KeyCheck) e).matches));
        assertEquals("828dbbbe3725f7c6", s.tileId());

        List<TileEvent> rung = tile.run(s, s.ring(TileSession.Strength.HIGH, 30));
        assertTrue(rung.contains(TileEvent.Simple.RING_STARTED), rung.toString());
        assertEquals("05020103", hex(tile.lastCommand)); // no duration: TSD not advertised

        List<TileEvent> stopped = tile.run(s, s.stop());
        assertTrue(stopped.contains(TileEvent.Simple.RING_STOPPED), stopped.toString());

        // Keep-alive: tile checks, we answer.
        List<TileEvent> tka = tile.run(s, s.receive(tile.channelFrame(unhex("0a03"))));
        assertEquals("0803", hex(tile.lastCommand), tka.toString());

        // Button press notification.
        assertEquals(List.of(TileEvent.Simple.DOUBLE_PRESS), s.receive(tile.channelFrame(unhex("060202"))));
    }

    @Test
    void rejectedOptionalSetupStepsDoNotBlockRinging() {
        FakeTile tile = new FakeTile(KEY, unhex("2dde2213"));
        tile.rejectSongMap = true;
        tile.rejectTcu = true;
        TileSession s = new TileSession(KEY, null, RAND_A, TOKEN, () -> 0);
        List<TileEvent> all = tile.run(s, s.start());
        assertEquals(TileSession.State.READY, s.state(), all.toString());
        assertTrue(tile.run(s, s.ring(TileSession.Strength.LOW, 5)).contains(TileEvent.Simple.RING_STARTED));
    }

    @Test
    void wrongKeyIsReported() {
        FakeTile tile = new FakeTile(KEY, unhex("2dde2213"));
        byte[] wrong = KEY.clone();
        wrong[0] ^= 1;
        TileSession s = new TileSession(wrong, null, RAND_A, TOKEN, () -> 0);
        List<TileEvent> all = tile.run(s, s.start());
        assertEquals(TileSession.State.FAILED, s.state());
        assertTrue(all.stream().anyMatch(e -> e instanceof TileEvent.KeyCheck && !((TileEvent.KeyCheck) e).matches));
        TileEvent last = all.get(all.size() - 1);
        assertInstanceOf(TileEvent.Failure.class, last);
        assertTrue(((TileEvent.Failure) last).message.contains("auth key"), last.toString());
    }
}
