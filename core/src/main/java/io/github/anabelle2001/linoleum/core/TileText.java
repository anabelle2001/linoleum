package io.github.anabelle2001.linoleum.core;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The text form of a tile (ADR-0006, proposed):
 * {@code linoleum:tile?v=1&name=Keys&id=0123456789abcdef&key=<base64url>&tdt=…&mac=…}.
 */
public final class TileText {
    private TileText() {}

    public static final String PREFIX = "linoleum:tile?";

    public static String encode(Tile t) {
        Map<String, String> q = new LinkedHashMap<>();
        q.put("v", "1");
        q.put("name", t.name());
        q.put("id", t.id());
        q.put("key", b64(t.authKey()));
        if (t.tdtConfig() != null) q.put("tdt", b64(t.tdtConfig()));
        if (t.mac() != null) q.put("mac", t.mac());
        if (t.model() != null) q.put("model", t.model());
        if (t.firmware() != null) q.put("fw", t.firmware());
        StringBuilder sb = new StringBuilder(PREFIX);
        boolean first = true;
        for (Map.Entry<String, String> e : q.entrySet()) {
            if (!first) sb.append('&');
            first = false;
            sb.append(e.getKey()).append('=').append(percentEncode(e.getValue()));
        }
        return sb.toString();
    }

    /** Parse one tile. Tolerates surrounding whitespace (pasted from a QR scanner). */
    public static Tile decode(String text) {
        String s = text.trim();
        if (!s.startsWith(PREFIX)) throw new IllegalArgumentException("not a Linoleum tile (should start with " + PREFIX + ")");
        Map<String, String> q = new LinkedHashMap<>();
        for (String pair : s.substring(PREFIX.length()).split("&")) {
            if (pair.isEmpty()) continue;
            int eq = pair.indexOf('=');
            String k = eq < 0 ? pair : pair.substring(0, eq);
            String v = eq < 0 ? "" : percentDecode(pair.substring(eq + 1));
            q.putIfAbsent(k, v);
        }
        String v = q.get("v");
        if (!"1".equals(v)) throw new IllegalArgumentException("unsupported tile text version " + v);
        if (!q.containsKey("key")) throw new IllegalArgumentException("tile text has no key");
        return new Tile(q.get("name"), q.get("id"), unb64(q.get("key")),
                q.containsKey("tdt") ? unb64(q.get("tdt")) : null,
                q.get("mac"), q.get("model"), q.get("fw"));
    }

    /** Parse every tile line in a block of text; blank lines and {@code #} comments are skipped. */
    public static List<Tile> decodeAll(String text) {
        List<Tile> out = new ArrayList<>();
        for (String line : text.split("\\R")) {
            String l = line.trim();
            if (l.isEmpty() || l.startsWith("#")) continue;
            out.add(decode(l));
        }
        return out;
    }

    private static String b64(byte[] b) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    private static byte[] unb64(String s) {
        // Accept both base64url and standard base64, with or without padding.
        return Base64.getUrlDecoder().decode(s.replace('+', '-').replace('/', '_').replace("=", ""));
    }

    private static boolean unreserved(int c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')
                || c == '-' || c == '_' || c == '.' || c == '~' || c == ':';
    }

    static String percentEncode(String s) {
        StringBuilder sb = new StringBuilder();
        for (byte b : s.getBytes(StandardCharsets.UTF_8)) {
            int c = b & 0xff;
            if (unreserved(c)) sb.append((char) c);
            else sb.append('%').append(Character.toUpperCase(Character.forDigit(c >> 4, 16)))
                    .append(Character.toUpperCase(Character.forDigit(c & 0xf, 16)));
        }
        return sb.toString();
    }

    static String percentDecode(String s) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '%' && i + 2 < s.length()) {
                out.write(Integer.parseInt(s.substring(i + 1, i + 3), 16));
                i += 2;
            } else if (c == '+') {
                out.write(' ');
            } else {
                byte[] b = String.valueOf(c).getBytes(StandardCharsets.UTF_8);
                out.write(b, 0, b.length);
            }
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }
}
