package io.github.anabelle2001.linoleum.core;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Works out which saved tile an advertisement came from, without connecting.
 *
 * <ul>
 *   <li>Newer firmware puts a rotating 8-byte privateId in the 0xFEED service
 *       data ({@code version=2, flags, privateId[8]}). We precompute every
 *       privateId each tile can use (8641 per tile, about 90 days) and look it up.
 *   <li>Older firmware uses a fixed MAC equal to the first 6 bytes of the tile ID
 *       (sometimes with the top two bits set to mark a static-random address).
 * </ul>
 *
 * See docs/protocol.md. Both rules are from public reverse engineering, verified
 * by others on real tiles, but not yet by this project.
 */
public final class TileMatcher {
    public static final int PRIVATE_ID_COUNTERS = 8641;

    private final Map<String, Tile> byPrivateId = new HashMap<>();
    private final List<Tile> tiles;

    public TileMatcher(List<Tile> tiles) {
        this.tiles = new ArrayList<>(tiles);
        for (Tile t : tiles) {
            byte[] seed = privateIdSeed(t);
            for (int ctr = 0; ctr < PRIVATE_ID_COUNTERS; ctr++) {
                byPrivateId.put(Bytes.hex(privateId(seed, ctr)), t);
            }
        }
    }

    /** {@code seed = H(authKey, tileId || "identity")[0:16]}. */
    static byte[] privateIdSeed(Tile t) {
        byte[] h = TileCrypto.h(t.authKey(), t.idBytes(), "identity".getBytes(StandardCharsets.US_ASCII));
        return Arrays.copyOf(h, 16);
    }

    /** {@code privateId = H(seed, uint32_LE(counter))[0:8]}. */
    static byte[] privateId(byte[] seed, int counter) {
        return Arrays.copyOf(TileCrypto.h(seed, Bytes.le32(counter)), 8);
    }

    /**
     * @param mac the advertiser's address, e.g. {@code "E1:23:45:67:89:AB"} (may be null)
     * @param feedServiceData service data for UUID 0xFEED (may be null)
     * @return the matching tile, or null
     */
    public Tile match(String mac, byte[] feedServiceData) {
        if (feedServiceData != null && feedServiceData.length >= 10) {
            Tile t = byPrivateId.get(Bytes.hex(Arrays.copyOfRange(feedServiceData, 2, 10)));
            if (t != null) return t;
        }
        if (feedServiceData != null && feedServiceData.length >= 8 && feedServiceData[0] == 0) {
            // Version 0: some old firmware may put the tile id itself here.
            for (int off = 0; off + 8 <= feedServiceData.length; off++) {
                String id = Bytes.hex(Arrays.copyOfRange(feedServiceData, off, off + 8));
                for (Tile t : tiles) if (t.id().equals(id)) return t;
            }
        }
        if (mac != null) {
            byte[] addr;
            try {
                addr = Bytes.unhex(mac);
            } catch (IllegalArgumentException e) {
                return null;
            }
            if (addr.length != 6) return null;
            for (Tile t : tiles) {
                if (t.mac() != null && t.mac().equals(mac.toUpperCase(Locale.ROOT))) return t;
                byte[] prefix = Arrays.copyOf(t.idBytes(), 6);
                if (Arrays.equals(addr, prefix)) return t;
                prefix[0] = (byte) (prefix[0] | 0xC0);
                if (Arrays.equals(addr, prefix)) return t;
            }
        }
        return null;
    }
}
