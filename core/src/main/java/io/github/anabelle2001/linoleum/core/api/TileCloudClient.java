package io.github.anabelle2001.linoleum.core.api;

import io.github.anabelle2001.linoleum.core.Tile;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The one piece of Linoleum that talks to the internet: an optional,
 * user-initiated import of tiles (ID + auth key) from Tile's official API
 * (ADR-0002). Same requests as the {@code pytile} library and
 * {@code tools/tile-keys-wizard.py}. Never call this without an explicit user action.
 *
 * <p>Blocking; call it off the UI thread. Nothing (email, password, cookie) is kept
 * after {@link #fetchTiles} returns.
 */
public final class TileCloudClient {
    static final String API = "https://production.tile-api.com/api/v1";
    private static final String APP_ID = "ios-tile-production";
    private static final String APP_VERSION = "2.89.1.4774";

    /** Thrown for wrong credentials. */
    public static final class InvalidCredentialsException extends IOException {
        private static final long serialVersionUID = 1L;

        InvalidCredentialsException() {
            super("Tile rejected the email or password");
        }
    }

    /** One tile as returned by the cloud, with a note if it could not be imported. */
    public static final class Result {
        public final List<Tile> tiles;
        public final List<String> skipped;

        Result(List<Tile> tiles, List<String> skipped) {
            this.tiles = tiles;
            this.skipped = skipped;
        }
    }

    private final String clientUuid = UUID.randomUUID().toString();
    private String cookie = "";

    public static Result fetchTiles(String email, char[] password) throws IOException {
        return new TileCloudClient().fetch(email, password);
    }

    private Result fetch(String email, char[] password) throws IOException {
        Map<String, String> client = new LinkedHashMap<>();
        client.put("app_id", APP_ID);
        client.put("app_version", APP_VERSION);
        client.put("locale", "en-US");
        call("PUT", "clients/" + clientUuid, client);

        Map<String, String> login = new LinkedHashMap<>();
        login.put("email", email);
        login.put("password", new String(password));
        try {
            call("POST", "clients/" + clientUuid + "/sessions", login);
        } catch (HttpStatusException e) {
            if (e.status == 401 || e.status == 403) throw new InvalidCredentialsException();
            throw e;
        } finally {
            login.clear();
        }

        Object states = Json.at(call("GET", "tiles/tile_states", null), "result");
        List<Tile> tiles = new ArrayList<>();
        List<String> skipped = new ArrayList<>();
        if (states instanceof List) {
            for (Object st : (List<?>) states) {
                String id = Json.str(st, "tile_id");
                if (id == null) continue;
                Object r;
                try {
                    r = Json.at(call("GET", "tiles/" + URLEncoder.encode(id, "UTF-8"), null), "result");
                } catch (HttpStatusException e) {
                    skipped.add(id + (e.status == 412 ? ": Tile Label (no Bluetooth)" : ": HTTP " + e.status));
                    continue;
                }
                try {
                    tiles.add(toTile(r));
                } catch (IllegalArgumentException e) {
                    skipped.add(id + ": " + e.getMessage());
                }
            }
        }
        cookie = "";
        return new Result(tiles, skipped);
    }

    static Tile toTile(Object r) {
        String key = Json.str(r, "auth_key");
        if (key == null) throw new IllegalArgumentException("no auth key");
        String tdt = Json.str(r, "firmware", "expected_tdt_cmd_config");
        String model = Json.str(r, "product");
        return new Tile(Json.str(r, "name"), Json.str(r, "tile_uuid") != null ? Json.str(r, "tile_uuid") : Json.str(r, "tile_id"),
                Base64.getDecoder().decode(key),
                tdt == null || tdt.isEmpty() ? null : Base64.getDecoder().decode(tdt),
                null, model, Json.str(r, "firmware_version"));
    }

    static final class HttpStatusException extends IOException {
        private static final long serialVersionUID = 1L;

        final int status;

        HttpStatusException(int status, String path) {
            super("Tile API " + path + ": HTTP " + status);
            this.status = status;
        }
    }

    private Object call(String method, String path, Map<String, String> form) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(API + "/" + path).openConnection();
        try {
            c.setRequestMethod(method);
            c.setConnectTimeout(20_000);
            c.setReadTimeout(20_000);
            c.setInstanceFollowRedirects(false);
            c.setRequestProperty("User-Agent", "Tile/4774 CFNetwork/1312 Darwin/21.0.0");
            c.setRequestProperty("tile_api_version", "1.0");
            c.setRequestProperty("tile_app_id", APP_ID);
            c.setRequestProperty("tile_app_version", APP_VERSION);
            c.setRequestProperty("tile_client_uuid", clientUuid);
            c.setRequestProperty("Accept", "application/json");
            if (!cookie.isEmpty()) c.setRequestProperty("Cookie", cookie);
            if (form != null) {
                byte[] body = formEncode(form);
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
                try (OutputStream o = c.getOutputStream()) {
                    o.write(body);
                }
                java.util.Arrays.fill(body, (byte) 0);
            }
            int status = c.getResponseCode();
            StringBuilder sb = new StringBuilder(cookie);
            for (Map.Entry<String, List<String>> h : c.getHeaderFields().entrySet()) {
                // Header names are case-insensitive (HTTP/2 servers send them lower-case).
                if (h.getKey() == null || !h.getKey().equalsIgnoreCase("Set-Cookie")) continue;
                for (String sc : h.getValue()) {
                    if (sb.length() > 0) sb.append("; ");
                    sb.append(sc.split(";", 2)[0]);
                }
            }
            cookie = sb.toString();
            if (status / 100 != 2) throw new HttpStatusException(status, path.split("/")[0]);
            try (InputStream in = c.getInputStream()) {
                return Json.parse(new String(readAll(in), StandardCharsets.UTF_8));
            }
        } finally {
            c.disconnect();
        }
    }

    private static byte[] formEncode(Map<String, String> form) throws IOException {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : form.entrySet()) {
            if (sb.length() > 0) sb.append('&');
            sb.append(URLEncoder.encode(e.getKey(), "UTF-8")).append('=').append(URLEncoder.encode(e.getValue(), "UTF-8"));
        }
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
        return out.toByteArray();
    }
}
