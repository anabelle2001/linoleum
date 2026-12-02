package io.github.anabelle2001.linoleum.gtk;

import io.github.anabelle2001.linoleum.core.Tile;
import io.github.anabelle2001.linoleum.core.TileEvent;
import io.github.anabelle2001.linoleum.core.TileMatcher;
import io.github.anabelle2001.linoleum.core.TileSession;
import io.github.anabelle2001.linoleum.core.TileStore;
import io.github.anabelle2001.linoleum.gtk.bluez.Bluez;
import io.github.anabelle2001.linoleum.gtk.bluez.TileLink;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BiConsumer;
import org.gnome.glib.GLib;

/**
 * Saved tiles + what the scanner sees + open connections. Lives on the GTK main
 * thread; listeners are always called there.
 */
public final class TileManager {
    /** Live state for one saved tile. */
    public static final class Status {
        public Integer rssi;
        public long lastSeenMillis;
        public String devicePath;
        public String activity; // e.g. "Connecting", "Ringing", or an error
        public boolean ringing;
    }

    private final TileStore store;
    private final Bluez bluez; // null when Bluetooth is unavailable
    private final String bluetoothError;
    private List<Tile> tiles = new ArrayList<>();
    private TileMatcher matcher = new TileMatcher(List.of());
    private final Map<String, Status> status = new HashMap<>();
    private final Map<String, TileLink> links = new HashMap<>();
    private final Map<String, Integer> idleTimers = new HashMap<>();
    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();
    private final List<BiConsumer<Tile, TileEvent>> eventListeners = new CopyOnWriteArrayList<>();

    public TileManager(TileStore store) {
        this.store = store;
        Bluez b = null;
        String err = null;
        try {
            b = new Bluez();
            b.onDevice(this::onDevice);
            b.startScan();
        } catch (IOException e) {
            err = e.getMessage();
        }
        bluez = b;
        bluetoothError = err;
        reload();
    }

    public String bluetoothError() {
        return bluetoothError;
    }

    public List<Tile> tiles() {
        return tiles;
    }

    public Status status(Tile t) {
        return status.computeIfAbsent(t.id(), k -> new Status());
    }

    public void onChange(Runnable r) {
        listeners.add(r);
    }

    public void onTileEvent(BiConsumer<Tile, TileEvent> l) {
        eventListeners.add(l);
    }

    public TileStore store() {
        return store;
    }

    public void reload() {
        try {
            tiles = store.load();
        } catch (IOException | IllegalArgumentException e) {
            tiles = new ArrayList<>();
            System.err.println("Cannot read " + store.file() + ": " + e.getMessage());
        }
        matcher = new TileMatcher(tiles);
        if (bluez != null) for (Bluez.Device d : bluez.devices()) onDevice(d);
        changed();
    }

    public void add(List<Tile> incoming) throws IOException {
        store.upsert(incoming);
        reload();
    }

    public void remove(Tile t) throws IOException {
        TileLink l = links.remove(t.id());
        if (l != null) l.close();
        store.remove(t.id());
        reload();
    }

    public void rename(Tile t, String name) throws IOException {
        store.upsert(List.of(t.withName(name)));
        reload();
    }

    private void onDevice(Bluez.Device d) {
        Tile t = matcher.match(d.address, d.feedServiceData);
        if (t == null) return;
        Status s = status(t);
        s.devicePath = d.path;
        s.rssi = d.rssi;
        s.lastSeenMillis = Math.max(s.lastSeenMillis, d.lastSeenMillis);
        changed();
    }

    /** Connect if needed, then ring. */
    public void ring(Tile t) {
        Status s = status(t);
        if (bluez == null) {
            report(t, new TileEvent.Failure("Bluetooth unavailable: " + bluetoothError));
            return;
        }
        if (s.devicePath == null) {
            report(t, new TileEvent.Failure("Not nearby. Make sure the tile is in range and not connected to another phone."));
            return;
        }
        withLink(t, link -> link.ring(TileSession.Strength.HIGH, 30));
    }

    public void stop(Tile t) {
        TileLink l = links.get(t.id());
        if (l != null && l.isReady()) l.stopRinging();
    }

    private void withLink(Tile t, java.util.function.Consumer<TileLink> action) {
        TileLink existing = links.get(t.id());
        if (existing != null && existing.isReady()) {
            action.accept(existing);
            keepAlive(t);
            return;
        }
        if (existing != null) existing.close();
        TileLink link = new TileLink(bluez, status(t).devicePath, t, e -> GLib.idleAddOnce(() -> report(t, e)));
        links.put(t.id(), link);
        link.open().whenComplete((ok, err) -> GLib.idleAddOnce(() -> {
            if (err == null) {
                action.accept(link);
                keepAlive(t);
            } else {
                links.remove(t.id(), link);
            }
        }));
    }

    /** Disconnect two minutes after the last action, so the official app/other devices can connect. */
    private void keepAlive(Tile t) {
        Integer old = idleTimers.remove(t.id());
        if (old != null) org.gnome.glib.Source.remove(old);
        idleTimers.put(t.id(), GLib.timeoutAddSeconds(GLib.PRIORITY_DEFAULT, 120, () -> {
            idleTimers.remove(t.id());
            TileLink l = links.remove(t.id());
            if (l != null) l.close();
            Status s = status(t);
            s.activity = null;
            s.ringing = false;
            changed();
            return false;
        }));
    }

    private void report(Tile t, TileEvent e) {
        Status s = status(t);
        if (e instanceof TileEvent.Progress) s.activity = ((TileEvent.Progress) e).message;
        if (e instanceof TileEvent.Failure) {
            s.activity = ((TileEvent.Failure) e).message;
            s.ringing = false;
        }
        if (e == TileEvent.Simple.RING_STARTED) {
            s.ringing = true;
            s.activity = "Ringing";
        }
        if (e == TileEvent.Simple.RING_STOPPED) {
            s.ringing = false;
            s.activity = "Connected";
        }
        if (e == TileEvent.Simple.AUTHENTICATED) s.activity = "Connected";
        for (BiConsumer<Tile, TileEvent> l : eventListeners) l.accept(t, e);
        changed();
    }

    private void changed() {
        for (Runnable r : listeners) r.run();
    }

    public void shutdown() {
        for (TileLink l : links.values()) l.close();
        links.clear();
        if (bluez != null) bluez.stopScan();
    }
}
