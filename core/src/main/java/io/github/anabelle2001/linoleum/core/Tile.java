package io.github.anabelle2001.linoleum.core;

import java.util.Arrays;
import java.util.Locale;
import java.util.Objects;

/**
 * One tile the user owns: a name, public identifiers, and the private auth key.
 * Immutable. See ADR-0006 for the text form ({@link TileText}).
 */
public final class Tile {
    private final String name;
    private final String id;
    private final byte[] authKey;
    private final byte[] tdtConfig;
    private final String mac;
    private final String model;
    private final String firmware;

    public Tile(String name, String id, byte[] authKey, byte[] tdtConfig, String mac, String model, String firmware) {
        this.id = normalizeId(id);
        this.name = name == null || name.trim().isEmpty() ? this.id : name.trim();
        if (authKey == null || authKey.length != TileCrypto.AUTH_KEY_LENGTH) {
            throw new IllegalArgumentException("auth key must be 16 bytes");
        }
        this.authKey = authKey.clone();
        this.tdtConfig = tdtConfig == null || tdtConfig.length == 0 ? null : tdtConfig.clone();
        this.mac = mac == null || mac.trim().isEmpty() ? null : mac.toUpperCase(Locale.ROOT);
        this.model = blankToNull(model);
        this.firmware = blankToNull(firmware);
    }

    public static String normalizeId(String id) {
        if (id == null) throw new IllegalArgumentException("tile id missing");
        String t = id.trim().toLowerCase(Locale.ROOT);
        if (!t.matches("[0-9a-f]{16}")) throw new IllegalArgumentException("tile id must be 16 hex characters");
        return t;
    }

    public String name() { return name; }
    public String id() { return id; }
    public byte[] idBytes() { return Bytes.unhex(id); }
    public byte[] authKey() { return authKey.clone(); }
    public byte[] tdtConfig() { return tdtConfig == null ? null : tdtConfig.clone(); }
    public String mac() { return mac; }
    public String model() { return model; }
    public String firmware() { return firmware; }

    public Tile withName(String newName) {
        return new Tile(newName, id, authKey, tdtConfig, mac, model, firmware);
    }

    public Tile withDetails(String newMac, String newModel, String newFirmware) {
        return new Tile(name, id, authKey, tdtConfig,
                newMac != null ? newMac : mac,
                newModel != null ? newModel : model,
                newFirmware != null ? newFirmware : firmware);
    }

    @Override
    public boolean equals(Object o) {
        if (!(o instanceof Tile)) return false;
        Tile t = (Tile) o;
        return name.equals(t.name) && id.equals(t.id) && Arrays.equals(authKey, t.authKey)
                && Arrays.equals(tdtConfig, t.tdtConfig) && Objects.equals(mac, t.mac)
                && Objects.equals(model, t.model) && Objects.equals(firmware, t.firmware);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id, name);
    }

    /** Never includes the auth key. */
    @Override
    public String toString() {
        return "Tile[" + name + ", id=" + id + "]";
    }

    private static String blankToNull(String s) {
        return s == null || s.trim().isEmpty() ? null : s.trim();
    }
}
