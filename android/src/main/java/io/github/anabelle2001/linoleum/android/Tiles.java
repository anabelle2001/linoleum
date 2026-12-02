package io.github.anabelle2001.linoleum.android;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanFilter;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelUuid;
import io.github.anabelle2001.linoleum.core.Tile;
import io.github.anabelle2001.linoleum.core.TileEvent;
import io.github.anabelle2001.linoleum.core.TileGatt;
import io.github.anabelle2001.linoleum.core.TileMatcher;
import io.github.anabelle2001.linoleum.core.TileStore;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Saved tiles, live scan results and open connections. Used from the main
 * thread; listeners are called on the main thread.
 */
@SuppressLint("MissingPermission") // MainActivity only starts this after permissions are granted
final class Tiles {
    static final class Status {
        Integer rssi;
        long lastSeenMillis;
        String address;
        String activity;
        boolean ringing;
    }

    interface Listener {
        void changed();

        void event(Tile tile, TileEvent event);
    }

    private final Context context;
    private final TileStore store;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Map<String, Status> status = new HashMap<>();
    private final Map<String, GattLink> links = new HashMap<>();
    private final Map<String, Runnable> idleTimers = new HashMap<>();
    private List<Tile> tiles = new ArrayList<>();
    private TileMatcher matcher = new TileMatcher(new ArrayList<>());
    private BluetoothLeScanner scanner;
    private Listener listener;

    Tiles(Context context) {
        this.context = context.getApplicationContext();
        this.store = new TileStore(new File(context.getFilesDir(), "tiles.txt").toPath());
        reload();
    }

    void setListener(Listener l) {
        listener = l;
    }

    List<Tile> list() {
        return tiles;
    }

    Status status(Tile t) {
        Status s = status.get(t.id());
        if (s == null) {
            s = new Status();
            status.put(t.id(), s);
        }
        return s;
    }

    void reload() {
        try {
            tiles = store.load();
        } catch (IOException | IllegalArgumentException e) {
            tiles = new ArrayList<>();
        }
        matcher = new TileMatcher(tiles);
        changed();
    }

    void add(List<Tile> incoming) throws IOException {
        store.upsert(incoming);
        reload();
    }

    void rename(Tile t, String name) throws IOException {
        store.upsert(List.of(t.withName(name)));
        reload();
    }

    void remove(Tile t) throws IOException {
        GattLink l = links.remove(t.id());
        if (l != null) l.close();
        store.remove(t.id());
        reload();
    }

    /** @return null if scanning started, else a reason. */
    String startScan() {
        BluetoothManager bm = context.getSystemService(BluetoothManager.class);
        BluetoothAdapter adapter = bm == null ? null : bm.getAdapter();
        if (adapter == null || !adapter.isEnabled()) return context.getString(R.string.bluetooth_off);
        scanner = adapter.getBluetoothLeScanner();
        if (scanner == null) return context.getString(R.string.bluetooth_off);
        ParcelUuid feed = new ParcelUuid(TileGatt.SERVICE);
        List<ScanFilter> filters = List.of(
                new ScanFilter.Builder().setServiceUuid(feed).build(),
                new ScanFilter.Builder().setServiceData(feed, new byte[0], new byte[0]).build());
        ScanSettings settings = new ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                .build();
        scanner.startScan(filters, settings, scanCallback);
        return null;
    }

    void stopScan() {
        if (scanner != null) {
            try {
                scanner.stopScan(scanCallback);
            } catch (IllegalStateException ignored) {
                // Bluetooth turned off meanwhile
            }
        }
    }

    private final ScanCallback scanCallback = new ScanCallback() {
        @Override
        public void onScanResult(int callbackType, ScanResult r) {
            byte[] data = r.getScanRecord() == null ? null
                    : r.getScanRecord().getServiceData(new ParcelUuid(TileGatt.SERVICE));
            Tile t = matcher.match(r.getDevice().getAddress(), data);
            if (t == null) return;
            Status s = status(t);
            s.rssi = r.getRssi();
            s.lastSeenMillis = System.currentTimeMillis();
            s.address = r.getDevice().getAddress();
            changed();
        }
    };

    void ring(Tile t) {
        Status s = status(t);
        GattLink existing = links.get(t.id());
        if (existing != null && existing.isReady()) {
            existing.ring();
            keepAlive(t);
            return;
        }
        if (s.address == null) {
            report(t, new TileEvent.Failure("Not nearby. Make sure the tile is in range and not connected to another phone."));
            return;
        }
        if (existing != null) existing.close();
        BluetoothManager bm = context.getSystemService(BluetoothManager.class);
        BluetoothDevice device = bm.getAdapter().getRemoteDevice(s.address);
        GattLink link = new GattLink(context, device, t, e -> main.post(() -> report(t, e)));
        links.put(t.id(), link);
        link.open(link::ring);
        keepAlive(t);
    }

    void stop(Tile t) {
        GattLink l = links.get(t.id());
        if (l != null && l.isReady()) l.stop();
    }

    /** Disconnect two minutes after the last action, so other devices can connect. */
    private void keepAlive(Tile t) {
        Runnable old = idleTimers.remove(t.id());
        if (old != null) main.removeCallbacks(old);
        Runnable r = () -> {
            idleTimers.remove(t.id());
            GattLink l = links.remove(t.id());
            if (l != null) l.close();
            Status s = status(t);
            s.activity = null;
            s.ringing = false;
            changed();
        };
        idleTimers.put(t.id(), r);
        main.postDelayed(r, 120_000);
    }

    private void report(Tile t, TileEvent e) {
        Status s = status(t);
        if (e instanceof TileEvent.Progress) s.activity = ((TileEvent.Progress) e).message;
        if (e instanceof TileEvent.Failure) {
            s.activity = ((TileEvent.Failure) e).message;
            s.ringing = false;
            links.remove(t.id());
        }
        if (e == TileEvent.Simple.AUTHENTICATED) s.activity = "Connected";
        if (e == TileEvent.Simple.RING_STARTED) {
            s.ringing = true;
            s.activity = "Ringing";
        }
        if (e == TileEvent.Simple.RING_STOPPED) {
            s.ringing = false;
            s.activity = "Connected";
        }
        if (listener != null) listener.event(t, e);
        changed();
    }

    private void changed() {
        if (listener != null) listener.changed();
    }

    void shutdown() {
        stopScan();
        for (GattLink l : links.values()) l.close();
        links.clear();
        for (Runnable r : idleTimers.values()) main.removeCallbacks(r);
        idleTimers.clear();
    }
}
