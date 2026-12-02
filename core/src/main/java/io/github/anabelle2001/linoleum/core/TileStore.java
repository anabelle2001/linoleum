package io.github.anabelle2001.linoleum.core;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;

/**
 * Tiles saved on this device: a text file with one {@link TileText} line per
 * tile (ADR-0006), readable only by the user where the file system allows it.
 * Desktop default: {@code $XDG_DATA_HOME/linoleum/tiles.txt}, the same file the
 * key wizard writes.
 */
public final class TileStore {
    private final Path file;

    public TileStore(Path file) {
        this.file = file;
    }

    public static Path desktopDefault() {
        String xdg = System.getenv("XDG_DATA_HOME");
        Path base = xdg != null && !xdg.isEmpty() ? Paths.get(xdg) : Paths.get(System.getProperty("user.home"), ".local", "share");
        return base.resolve("linoleum").resolve("tiles.txt");
    }

    public Path file() {
        return file;
    }

    public synchronized List<Tile> load() throws IOException {
        if (!Files.exists(file)) return new ArrayList<>();
        return new ArrayList<>(TileText.decodeAll(new String(Files.readAllBytes(file), StandardCharsets.UTF_8)));
    }

    public synchronized void save(List<Tile> tiles) throws IOException {
        Path dir = file.toAbsolutePath().getParent();
        Files.createDirectories(dir);
        StringBuilder sb = new StringBuilder("# Linoleum tiles. Contains secret keys: keep private.\n");
        for (Tile t : tiles) sb.append(TileText.encode(t)).append('\n');
        Path tmp = Files.createTempFile(dir, ".tiles", ".tmp");
        try {
            restrict(tmp);
            Files.write(tmp, sb.toString().getBytes(StandardCharsets.UTF_8));
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    /** Add or replace (by tile id) and save. Returns the new list. */
    public synchronized List<Tile> upsert(List<Tile> incoming) throws IOException {
        List<Tile> tiles = load();
        for (Tile t : incoming) {
            boolean replaced = false;
            for (int i = 0; i < tiles.size(); i++) {
                if (tiles.get(i).id().equals(t.id())) {
                    tiles.set(i, t);
                    replaced = true;
                }
            }
            if (!replaced) tiles.add(t);
        }
        save(tiles);
        return tiles;
    }

    public synchronized List<Tile> remove(String tileId) throws IOException {
        List<Tile> tiles = load();
        tiles.removeIf(t -> t.id().equals(tileId));
        save(tiles);
        return tiles;
    }

    private static void restrict(Path p) {
        try {
            Files.setPosixFilePermissions(p, PosixFilePermissions.fromString("rw-------"));
        } catch (UnsupportedOperationException | IOException ignored) {
            // Non-POSIX file systems (e.g. Android app-private storage is already private).
        }
    }
}
