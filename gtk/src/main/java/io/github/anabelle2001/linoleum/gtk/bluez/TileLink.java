package io.github.anabelle2001.linoleum.gtk.bluez;

import io.github.anabelle2001.linoleum.core.Bytes;
import io.github.anabelle2001.linoleum.core.Tile;
import io.github.anabelle2001.linoleum.core.TileEvent;
import io.github.anabelle2001.linoleum.core.TileGatt;
import io.github.anabelle2001.linoleum.core.TileSession;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.gnome.glib.Variant;

/**
 * One connection to one tile through BlueZ, driving a {@link TileSession}.
 * All Bluetooth work runs on a private worker thread; {@code events} is called
 * on that thread (UI code must hop back to the main loop itself).
 */
public final class TileLink implements AutoCloseable {
    private static final boolean DEBUG = System.getenv("LINOLEUM_DEBUG") != null;

    private final Bluez bluez;
    private final String devicePath;
    private final Tile tile;
    private final Consumer<TileEvent> events;
    private final ExecutorService worker;
    private final CompletableFuture<Void> authenticated = new CompletableFuture<>();
    private TileSession session;
    private String commandPath;
    private String responsePath;
    private volatile boolean closed;

    public TileLink(Bluez bluez, String devicePath, Tile tile, Consumer<TileEvent> events) {
        this.bluez = bluez;
        this.devicePath = devicePath;
        this.tile = tile;
        this.events = events;
        this.worker = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "tile-" + tile.id());
            t.setDaemon(true);
            return t;
        });
    }

    /** Connect and authenticate. Completes when the tile accepts commands. */
    public CompletableFuture<Void> open() {
        worker.execute(() -> {
            try {
                connect();
            } catch (Exception e) {
                fail(e.getMessage());
            }
        });
        return authenticated;
    }

    public void ring(TileSession.Strength strength, int seconds) {
        worker.execute(() -> handle(session.ring(strength, seconds)));
    }

    public void stopRinging() {
        worker.execute(() -> handle(session.stop()));
    }

    public boolean isReady() {
        return session != null && session.state() == TileSession.State.READY && !closed;
    }

    private void connect() throws IOException, InterruptedException {
        progress("Connecting");
        bluez.call(devicePath, Bluez.DEVICE, "Connect", null, 30_000);
        long deadline = System.currentTimeMillis() + 20_000;
        while (!bluez.getProperty(devicePath, Bluez.DEVICE, "ServicesResolved").getBoolean()) {
            if (System.currentTimeMillis() > deadline) throw new IOException("Tile services did not resolve");
            Thread.sleep(200);
        }
        for (Map.Entry<String, Variant> c : bluez.objectsUnder(devicePath, Bluez.CHARACTERISTIC).entrySet()) {
            String uuid = c.getValue().lookupValue("UUID", null).getString(null);
            if (uuid.equalsIgnoreCase(TileGatt.MEP_COMMAND.toString())) commandPath = c.getKey();
            if (uuid.equalsIgnoreCase(TileGatt.MEP_RESPONSE.toString())) responsePath = c.getKey();
        }
        if (commandPath == null || responsePath == null) {
            throw new IOException("This tile does not offer the MEP characteristics (very old firmware?)");
        }
        bluez.watchProperties(responsePath, (iface, changed) -> {
            if (!Bluez.CHARACTERISTIC.equals(iface)) return;
            Variant value = changed.lookupValue("Value", null);
            if (value == null) return;
            byte[] bytes = value.getDataAsBytes();
            worker.execute(() -> {
                if (DEBUG) System.err.println("[" + tile.id() + "] RX " + Bytes.hex(bytes));
                handle(session.receive(bytes));
            });
        });
        bluez.call(responsePath, Bluez.CHARACTERISTIC, "StartNotify", null, 10_000);
        session = new TileSession(tile.authKey(), tile.tdtConfig());
        handle(session.start());
    }

    private void handle(List<TileEvent> list) {
        for (TileEvent e : list) {
            if (DEBUG) System.err.println("[" + tile.id() + "] " + e);
            if (e instanceof TileEvent.Write) {
                try {
                    bluez.call(commandPath, Bluez.CHARACTERISTIC, "WriteValue",
                            Bluez.writeArgs(((TileEvent.Write) e).bytes, "command"), 5_000);
                } catch (IOException ex) {
                    fail("Write failed: " + ex.getMessage());
                    return;
                }
                continue;
            }
            if (e == TileEvent.Simple.AUTHENTICATED) authenticated.complete(null);
            if (e instanceof TileEvent.Failure) {
                fail(((TileEvent.Failure) e).message);
                return;
            }
            events.accept(e);
        }
    }

    private void progress(String m) {
        events.accept(new TileEvent.Progress(m));
    }

    private void fail(String message) {
        events.accept(new TileEvent.Failure(message));
        authenticated.completeExceptionally(new IOException(message));
        close();
    }

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        bluez.watchProperties(responsePath == null ? "" : responsePath, null);
        worker.execute(() -> {
            try {
                bluez.call(devicePath, Bluez.DEVICE, "Disconnect", null, 5_000);
            } catch (IOException ignored) {
                // already gone
            }
        });
        worker.shutdown();
        try {
            worker.awaitTermination(0, TimeUnit.MILLISECONDS);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
    }
}
