package io.github.anabelle2001.linoleum.core;

import static io.github.anabelle2001.linoleum.core.Bytes.unhex;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.zxing.BinaryBitmap;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class TileTextStoreMatcherTest {
    static final Tile KEYS = new Tile("Keys & Wallet ☂", "0123456789ABCDEF", TileCryptoTest.KEY,
            unhex("01020304"), null, "Tile Mate", "48.04.28.0");

    @Test
    void textRoundTrip() {
        String text = TileText.encode(KEYS);
        assertTrue(text.startsWith("linoleum:tile?v=1&name=Keys%20%26%20Wallet%20%E2%98%82&id=0123456789abcdef&key=AAECAwQFBgcICQoLDA0ODw"), text);
        assertEquals(KEYS, TileText.decode("  " + text + "\n"));
    }

    @Test
    void decodesWizardOutputAndStandardBase64() {
        // As written by tools/tile-keys-wizard.py
        Tile t = TileText.decode("linoleum:tile?v=1&name=Keys%20%26%20Wallet&id=0123456789abcdef&key=AAECAwQFBgcICQoLDA0ODw&tdt=AQIDBA&model=Tile%20Mate&fw=48.04.28.0");
        assertEquals("Keys & Wallet", t.name());
        // Standard base64 with padding, as Tile's API returns it.
        assertEquals(t.id(), TileText.decode("linoleum:tile?v=1&id=0123456789abcdef&key=AAECAwQFBgcICQoLDA0ODw==").id());
    }

    @Test
    void keepsPlusInStandardBase64() {
        Tile t = TileText.decode("linoleum:tile?v=1&id=0123456789abcdef&key=+wAAAAAAAAAAAAAAAAAAAA==");
        assertEquals((byte) 0xfb, t.authKey()[0]);
    }

    @Test
    void rejectsBadText() {
        assertThrows(IllegalArgumentException.class, () -> TileText.decode("hello"));
        assertThrows(IllegalArgumentException.class, () -> TileText.decode("linoleum:tile?v=1&id=0123456789abcdef&key=AAEC"));
        assertThrows(IllegalArgumentException.class, () -> TileText.decode("linoleum:tile?v=2&id=0123456789abcdef&key=AAECAwQFBgcICQoLDA0ODw"));
    }

    @Test
    void toStringHidesKey() {
        assertEquals("Tile[Keys & Wallet ☂, id=0123456789abcdef]", KEYS.toString());
    }

    @Test
    void storeIsPrivateAndUpserts(@TempDir Path dir) throws Exception {
        TileStore store = new TileStore(dir.resolve("sub/tiles.txt"));
        assertEquals(List.of(), store.load());
        store.upsert(List.of(KEYS));
        store.upsert(List.of(KEYS.withName("Keys")));
        List<Tile> loaded = store.load();
        assertEquals(1, loaded.size());
        assertEquals("Keys", loaded.get(0).name());
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(store.file())));
        assertEquals(List.of(), store.remove(KEYS.id()));
    }

    @Test
    void qrCodeDecodesBackToText() throws Exception {
        String text = TileText.encode(KEYS);
        QrCodes.Grid g = QrCodes.encode(text);
        int scale = 4, n = g.size() * scale;
        int[] argb = new int[n * n];
        byte[] gray = g.gray(scale);
        for (int i = 0; i < gray.length; i++) {
            int v = gray[i] & 0xff;
            argb[i] = 0xff000000 | (v << 16) | (v << 8) | v;
        }
        String decoded = new QRCodeReader().decode(new BinaryBitmap(new HybridBinarizer(new RGBLuminanceSource(n, n, argb)))).getText();
        assertEquals(text, decoded);
    }

    @Test
    void matcherByPrivateIdAndMac() {
        Tile other = new Tile("Other", "fedcba9876543210", unhex("ffeeddccbbaa99887766554433221100"), null, null, null, null);
        TileMatcher m = new TileMatcher(List.of(KEYS, other));
        assertSame(KEYS, m.match("11:22:33:44:55:66", unhex("0200217126503e575909")));
        assertSame(KEYS, m.match("01:23:45:67:89:AB", null));
        assertSame(other, m.match("FE:DC:BA:98:76:54", null)); // top two bits already set
        assertSame(KEYS, m.match("C1:23:45:67:89:AB", null)); // static-random variant
        assertNull(m.match("11:22:33:44:55:66", unhex("02000000000000000000")));
    }
}
