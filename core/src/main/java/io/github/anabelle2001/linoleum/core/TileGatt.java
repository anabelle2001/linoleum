package io.github.anabelle2001.linoleum.core;

import java.util.UUID;

/** Bluetooth identifiers used by Tile trackers. See docs/protocol.md. */
public final class TileGatt {
    private TileGatt() {}

    /** 16-bit service UUID advertised by activated tiles. */
    public static final int ACTIVATED_SERVICE_16 = 0xFEED;
    /** 16-bit service UUID advertised by tiles in shipping (unactivated) mode. */
    public static final int SHIPPING_SERVICE_16 = 0xFEEC;

    public static final UUID SERVICE = uuid16(ACTIVATED_SERVICE_16);
    public static final UUID SHIPPING_SERVICE = uuid16(SHIPPING_SERVICE_16);
    /** Write-without-response; we send TOA commands here (max 20 bytes). */
    public static final UUID MEP_COMMAND = UUID.fromString("9d410018-35d6-f4dd-ba60-e7bd8dc491c0");
    /** Notify; TOA responses arrive here. */
    public static final UUID MEP_RESPONSE = UUID.fromString("9d410019-35d6-f4dd-ba60-e7bd8dc491c0");
    /** Optional, readable 8-byte Tile ID (newer tiles only). */
    public static final UUID TILE_ID = UUID.fromString("9d410007-35d6-f4dd-ba60-e7bd8dc491c0");
    /** Client Characteristic Configuration Descriptor. */
    public static final UUID CCCD = uuid16(0x2902);

    public static final int MAX_WRITE = 20;

    public static UUID uuid16(int short16) {
        return UUID.fromString(String.format("0000%04x-0000-1000-8000-00805f9b34fb", short16));
    }
}
