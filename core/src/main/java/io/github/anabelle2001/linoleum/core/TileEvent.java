package io.github.anabelle2001.linoleum.core;

/** What a {@link TileSession} asks the transport to do, or reports to the UI. */
public interface TileEvent {

    /** Write these bytes to {@link TileGatt#MEP_COMMAND} (write without response). */
    final class Write implements TileEvent {
        public final byte[] bytes;

        public Write(byte[] bytes) {
            this.bytes = bytes;
        }

        @Override
        public String toString() {
            return "Write[" + Bytes.hex(bytes) + "]";
        }
    }

    /** Human-readable progress, e.g. "Authenticating". */
    final class Progress implements TileEvent {
        public final String message;

        public Progress(String message) {
            this.message = message;
        }

        @Override
        public String toString() {
            return "Progress[" + message + "]";
        }
    }

    /** Information the tile reports about itself before authentication. */
    final class Info implements TileEvent {
        public final String tileId;
        public final String firmware;
        public final String model;
        public final String hardware;

        public Info(String tileId, String firmware, String model, String hardware) {
            this.tileId = tileId;
            this.firmware = firmware;
            this.model = model;
            this.hardware = hardware;
        }

        @Override
        public String toString() {
            return "Info[id=" + tileId + " fw=" + firmware + " model=" + model + " hw=" + hardware + "]";
        }
    }

    /**
     * Whether the tile's AUTHENTICATE answer matches our key, per Tile's spec header.
     * Advisory only (see {@link TileCrypto#expectedSres}).
     */
    final class KeyCheck implements TileEvent {
        public final boolean matches;

        public KeyCheck(boolean matches) {
            this.matches = matches;
        }

        @Override
        public String toString() {
            return "KeyCheck[" + matches + "]";
        }
    }

    /** Secure channel is up; the tile accepts commands such as ring. */
    enum Simple implements TileEvent {
        AUTHENTICATED,
        RING_STARTED,
        RING_STOPPED,
        SINGLE_PRESS,
        DOUBLE_PRESS
    }

    /** The session cannot continue. */
    final class Failure implements TileEvent {
        public final String message;

        public Failure(String message) {
            this.message = message;
        }

        @Override
        public String toString() {
            return "Failure[" + message + "]";
        }
    }
}
