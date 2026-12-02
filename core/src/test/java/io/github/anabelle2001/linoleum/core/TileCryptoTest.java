package io.github.anabelle2001.linoleum.core;

import static io.github.anabelle2001.linoleum.core.Bytes.hex;
import static io.github.anabelle2001.linoleum.core.Bytes.unhex;
import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/**
 * Vectors computed with an independent Python implementation of the formulas in
 * docs/protocol.md (matching python-tile-ble and tile-ble-ha). Fake key, not a real tile.
 */
class TileCryptoTest {
    static final byte[] KEY = unhex("000102030405060708090a0b0c0d0e0f");
    static final byte[] RAND_A = unhex("101112131415161718191a1b1c1d");
    static final byte[] CHANNEL_RAND = unhex("303132333435363738393a3b3c");
    static final byte[] TOKEN = unhex("aabbccdd");

    @Test
    void sessionKey() {
        assertEquals("865cd7d671b644b47e78123080743818", hex(TileCrypto.sessionKey(KEY, RAND_A, CHANNEL_RAND, 2, TOKEN)));
    }

    @Test
    void micBothDirections() {
        byte[] sk = TileCrypto.sessionKey(KEY, RAND_A, CHANNEL_RAND, 2, TOKEN);
        assertEquals("46f3fee6", hex(TileCrypto.mic(sk, 1, TileCrypto.APP_TO_TILE, unhex("1213"))));
        assertEquals("1efb0436", hex(TileCrypto.mic(sk, 1, TileCrypto.TILE_TO_APP, unhex("010e2dde220000000013"))));
    }

    @Test
    void sres() {
        assertEquals("dbe7c118", hex(TileCrypto.expectedSres(KEY, RAND_A, unhex("40414243444546474849"))));
    }

    @Test
    void privateIds() {
        Tile t = new Tile("x", "0123456789abcdef", KEY, null, null, null, null);
        byte[] seed = TileMatcher.privateIdSeed(t);
        assertEquals("cd5e22ec4b027c36", hex(TileMatcher.privateId(seed, 0)));
        assertEquals("217126503e575909", hex(TileMatcher.privateId(seed, 1)));
        assertEquals("0db43ae01d910820", hex(TileMatcher.privateId(seed, 8640)));
    }
}
