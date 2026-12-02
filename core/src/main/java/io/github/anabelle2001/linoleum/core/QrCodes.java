package io.github.anabelle2001.linoleum.core;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import java.util.EnumMap;
import java.util.Map;

/** Renders text as a QR code, as a plain module grid any UI toolkit can draw. */
public final class QrCodes {
    private QrCodes() {}

    /** A square grid of modules; {@code dark(x, y)} is true for black modules. Includes a 4-module quiet zone. */
    public static final class Grid {
        private final BitMatrix m;

        Grid(BitMatrix m) {
            this.m = m;
        }

        public int size() {
            return m.getWidth();
        }

        public boolean dark(int x, int y) {
            return m.get(x, y);
        }

        /** Grey-scale pixels (0 = black, 255 = white), {@code scale} pixels per module, row-major. */
        public byte[] gray(int scale) {
            int n = size() * scale;
            byte[] px = new byte[n * n];
            for (int y = 0; y < n; y++) {
                for (int x = 0; x < n; x++) {
                    px[y * n + x] = dark(x / scale, y / scale) ? 0 : (byte) 255;
                }
            }
            return px;
        }
    }

    public static Grid encode(String text) {
        Map<EncodeHintType, Object> hints = new EnumMap<>(EncodeHintType.class);
        hints.put(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M);
        hints.put(EncodeHintType.CHARACTER_SET, "UTF-8");
        hints.put(EncodeHintType.MARGIN, 4);
        try {
            return new Grid(new QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, hints));
        } catch (WriterException e) {
            throw new IllegalArgumentException("text too long for a QR code", e);
        }
    }
}
