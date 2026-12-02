package io.github.anabelle2001.linoleum.core.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import io.github.anabelle2001.linoleum.core.Bytes;
import io.github.anabelle2001.linoleum.core.Tile;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Offline tests only: parsing a details response shaped like pytile's fixture. */
class TileCloudClientTest {
    static final String DETAILS = "{\"version\":1,\"result_code\":0,\"result\":{"
            + "\"tile_uuid\":\"19264d2dffdbca32\",\"name\":\"Wallet \\u2602\",\"product\":\"DUTCH1\","
            + "\"firmware_version\":\"01.12.14.0\",\"auth_key\":\"AAECAwQFBgcICQoLDA0ODw==\","
            + "\"firmware\":{\"security_level\":1,\"expected_tdt_cmd_config\":\"AQIDBA==\",\"expected_ppm\":null},"
            + "\"is_dead\":false,\"parents\":[],\"last_tile_state\":{\"latitude\":51.5,\"ts\":1597268798993}}}";

    @Test
    void parsesTileDetails() {
        Tile t = TileCloudClient.toTile(Json.at(Json.parse(DETAILS), "result"));
        assertEquals("Wallet ☂", t.name());
        assertEquals("19264d2dffdbca32", t.id());
        assertEquals("000102030405060708090a0b0c0d0e0f", Bytes.hex(t.authKey()));
        assertEquals("01020304", Bytes.hex(t.tdtConfig()));
        assertEquals("DUTCH1", t.model());
    }

    @Test
    void jsonBasics() {
        Object v = Json.parse(" {\"a\": [1, 2.5, true, null, \"x\\\"y\"], \"b\": {}} ");
        List<?> a = (List<?>) Json.at(v, "a");
        assertEquals(5, a.size());
        assertEquals(1L, a.get(0));
        assertEquals(2.5, a.get(1));
        assertEquals(true, a.get(2));
        assertNull(a.get(3));
        assertEquals("x\"y", a.get(4));
        assertNull(Json.at(v, "b", "c"));
    }
}
