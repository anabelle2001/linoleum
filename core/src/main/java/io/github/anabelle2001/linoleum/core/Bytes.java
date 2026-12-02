package io.github.anabelle2001.linoleum.core;

import java.io.ByteArrayOutputStream;
import java.util.Arrays;

/** Small byte helpers (hex, concatenation, little-endian integers). */
public final class Bytes {
    private Bytes() {}

    private static final char[] HEX = "0123456789abcdef".toCharArray();

    public static String hex(byte[] b) {
        char[] out = new char[b.length * 2];
        for (int i = 0; i < b.length; i++) {
            out[2 * i] = HEX[(b[i] >> 4) & 0xf];
            out[2 * i + 1] = HEX[b[i] & 0xf];
        }
        return new String(out);
    }

    public static byte[] unhex(String s) {
        String t = s.replace(":", "").replace(" ", "");
        if (t.length() % 2 != 0) throw new IllegalArgumentException("odd-length hex: " + s);
        byte[] out = new byte[t.length() / 2];
        for (int i = 0; i < out.length; i++) {
            int hi = Character.digit(t.charAt(2 * i), 16);
            int lo = Character.digit(t.charAt(2 * i + 1), 16);
            if (hi < 0 || lo < 0) throw new IllegalArgumentException("not hex: " + s);
            out[i] = (byte) ((hi << 4) | lo);
        }
        return out;
    }

    /** Concatenate byte arrays and single bytes (passed as {@link Integer}). */
    public static byte[] concat(Object... parts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (Object p : parts) {
            if (p instanceof byte[]) {
                byte[] b = (byte[]) p;
                out.write(b, 0, b.length);
            } else if (p instanceof Integer) {
                out.write((Integer) p);
            } else {
                throw new IllegalArgumentException("unsupported part " + p);
            }
        }
        return out.toByteArray();
    }

    public static byte[] slice(byte[] b, int from, int to) {
        return Arrays.copyOfRange(b, from, to);
    }

    public static byte[] le64(long v) {
        byte[] out = new byte[8];
        for (int i = 0; i < 8; i++) out[i] = (byte) (v >>> (8 * i));
        return out;
    }

    public static byte[] le32(long v) {
        byte[] out = new byte[4];
        for (int i = 0; i < 4; i++) out[i] = (byte) (v >>> (8 * i));
        return out;
    }

    public static byte[] le16(int v) {
        return new byte[] {(byte) v, (byte) (v >>> 8)};
    }

    public static int u8(byte b) {
        return b & 0xff;
    }
}
