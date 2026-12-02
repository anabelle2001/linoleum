package io.github.anabelle2001.linoleum.gtk;

import io.github.anabelle2001.linoleum.core.Bytes;
import io.github.anabelle2001.linoleum.core.Tile;
import io.github.anabelle2001.linoleum.core.TileEvent;
import io.github.anabelle2001.linoleum.core.TileMatcher;
import io.github.anabelle2001.linoleum.core.TileStore;
import io.github.anabelle2001.linoleum.gtk.bluez.Bluez;
import java.util.List;
import org.gnome.gio.ApplicationFlags;
import org.gnome.glib.GLib;
import org.gnome.glib.MainLoop;
import org.gnome.gtk.Application;

/**
 * Entry point. With no arguments, opens the GTK window. For testing against
 * real tiles without the GUI:
 *
 * <pre>
 *   linoleum scan            list Tile advertisements and which saved tile they are
 *   linoleum ring &lt;id|name&gt;  connect, authenticate and ring (Ctrl+C to stop)
 * </pre>
 *
 * Set {@code LINOLEUM_DEBUG=1} to print every protocol message (no keys are printed).
 */
public final class Main {
    public static final String APP_ID = "io.github.anabelle2001.Linoleum";

    public static void main(String[] args) throws Exception {
        if (args.length > 0 && args[0].equals("scan")) {
            System.exit(scan());
        } else if (args.length > 1 && args[0].equals("ring")) {
            System.exit(ring(args[1]));
        } else if (args.length > 0 && !args[0].startsWith("--")) {
            System.err.println("usage: linoleum [scan | ring <tile id or name>]");
            System.exit(2);
        }
        Application app = new Application(APP_ID, ApplicationFlags.DEFAULT_FLAGS);
        app.onStartup(Main::registerIcons);
        app.onActivate(() -> {
            if (app.getActiveWindow() != null) {
                app.getActiveWindow().present();
                return;
            }
            new MainWindow(app, new TileManager(new TileStore(TileStore.desktopDefault()))).present();
        });
        System.exit(app.run(new String[0]));
    }

    /** Copy bundled icons to the user cache and add them to the icon theme search path. */
    static void registerIcons() {
        String[] files = {
            "hicolor/scalable/apps/" + APP_ID + ".svg",
            "hicolor/symbolic/apps/" + APP_ID + "-symbolic.svg",
        };
        String cache = System.getenv("XDG_CACHE_HOME");
        java.nio.file.Path root = (cache != null && !cache.isEmpty()
                ? java.nio.file.Paths.get(cache) : java.nio.file.Paths.get(System.getProperty("user.home"), ".cache"))
                .resolve("linoleum").resolve("icons");
        try {
            for (String f : files) {
                try (java.io.InputStream in = Main.class.getResourceAsStream("icons/" + f)) {
                    if (in == null) continue;
                    java.nio.file.Path out = root.resolve(f);
                    java.nio.file.Files.createDirectories(out.getParent());
                    java.nio.file.Files.copy(in, out, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                }
            }
            org.gnome.gtk.IconTheme.getForDisplay(org.gnome.gdk.Display.getDefault()).addSearchPath(root.toString());
        } catch (java.io.IOException e) {
            System.err.println("Could not install icons: " + e.getMessage());
        }
        org.gnome.gtk.Window.setDefaultIconName(APP_ID);
    }

    private static int scan() throws Exception {
        List<Tile> tiles = new TileStore(TileStore.desktopDefault()).load();
        TileMatcher matcher = new TileMatcher(tiles);
        System.out.println("Saved tiles: " + tiles.size() + ". Scanning for Tile advertisements (Ctrl+C to stop)…");
        Bluez bluez = new Bluez();
        bluez.onDevice(d -> {
            if (d.lastSeenMillis == 0) return;
            Tile t = matcher.match(d.address, d.feedServiceData);
            System.out.printf("%s  rssi=%-4s  feed=%-22s  %s%n", d.address, d.rssi,
                    d.feedServiceData == null ? "-" : Bytes.hex(d.feedServiceData),
                    t == null ? "(unknown tile)" : t.name() + " [" + t.id() + "]");
        });
        bluez.startScan();
        new MainLoop(null, false).run();
        return 0;
    }

    private static int ring(String which) throws Exception {
        TileManager m = new TileManager(new TileStore(TileStore.desktopDefault()));
        if (m.bluetoothError() != null) {
            System.err.println("Bluetooth unavailable: " + m.bluetoothError());
            return 1;
        }
        Tile tile = null;
        for (Tile t : m.tiles()) if (t.id().equalsIgnoreCase(which) || t.name().equalsIgnoreCase(which)) tile = t;
        if (tile == null) {
            System.err.println("No saved tile called " + which + ". Saved: " + m.tiles());
            return 1;
        }
        Tile target = tile;
        MainLoop loop = new MainLoop(null, false);
        int[] exit = {1};
        m.onTileEvent((t, e) -> {
            System.out.println(t.name() + ": " + e);
            if (e instanceof TileEvent.Failure) {
                loop.quit();
            }
            if (e == TileEvent.Simple.RING_STARTED) exit[0] = 0;
        });
        System.out.println("Waiting up to 30 s to see " + target.name() + "…");
        long deadline = System.currentTimeMillis() + 30_000;
        GLib.timeoutAdd(GLib.PRIORITY_DEFAULT, 500, () -> {
            if (m.status(target).devicePath != null) {
                m.ring(target);
                return false;
            }
            if (System.currentTimeMillis() > deadline) {
                System.err.println("Not seen. Is it nearby, and not connected to another phone?");
                loop.quit();
                return false;
            }
            return true;
        });
        GLib.timeoutAddSeconds(GLib.PRIORITY_DEFAULT, 90, () -> {
            loop.quit();
            return false;
        });
        loop.run();
        m.shutdown();
        return exit[0];
    }
}
