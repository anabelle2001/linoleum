package io.github.anabelle2001.linoleum.android;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothProfile;
import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.Log;
import io.github.anabelle2001.linoleum.core.Bytes;
import io.github.anabelle2001.linoleum.core.Tile;
import io.github.anabelle2001.linoleum.core.TileEvent;
import io.github.anabelle2001.linoleum.core.TileGatt;
import io.github.anabelle2001.linoleum.core.TileSession;
import java.util.ArrayDeque;
import java.util.List;
import java.util.function.Consumer;

/**
 * One GATT connection to one tile, driving a {@link TileSession}. Android allows
 * one GATT operation at a time, so writes are queued and sent one per
 * onCharacteristicWrite. Everything runs on a private handler thread;
 * {@code events} is called on that thread.
 */
@SuppressLint("MissingPermission") // callers check BLUETOOTH_CONNECT first
final class GattLink {
    private static final String TAG = "Linoleum";

    private final Context context;
    private final BluetoothDevice device;
    private final Tile tile;
    private final Consumer<TileEvent> events;
    private final HandlerThread thread;
    private final Handler handler;
    private final ArrayDeque<byte[]> writes = new ArrayDeque<>();
    private boolean writing;
    private BluetoothGatt gatt;
    private BluetoothGattCharacteristic command;
    private TileSession session;
    private Runnable onReady;
    private volatile boolean closed;

    GattLink(Context context, BluetoothDevice device, Tile tile, Consumer<TileEvent> events) {
        this.context = context.getApplicationContext();
        this.device = device;
        this.tile = tile;
        this.events = events;
        thread = new HandlerThread("tile-" + tile.id());
        thread.start();
        handler = new Handler(thread.getLooper());
    }

    /** Connect and authenticate, then run {@code then} on the link thread. */
    void open(Runnable then) {
        handler.post(() -> {
            onReady = then;
            events.accept(new TileEvent.Progress("Connecting"));
            gatt = device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE, 0, handler);
        });
    }

    boolean isReady() {
        return !closed && session != null && session.state() == TileSession.State.READY;
    }

    void ring() {
        handler.post(() -> handle(session.ring(TileSession.Strength.HIGH, 30)));
    }

    void stop() {
        handler.post(() -> handle(session.stop()));
    }

    void close() {
        if (closed) return;
        closed = true;
        handler.post(() -> {
            if (gatt != null) {
                gatt.disconnect();
                gatt.close();
            }
            thread.quitSafely();
        });
    }

    private final BluetoothGattCallback callback = new BluetoothGattCallback() {
        @Override
        public void onConnectionStateChange(BluetoothGatt g, int status, int newState) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                events.accept(new TileEvent.Progress("Discovering services"));
                g.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH);
                g.discoverServices();
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED && !closed) {
                fail(status == BluetoothGatt.GATT_SUCCESS ? "Disconnected" : "Connection lost (status " + status + ")");
            }
        }

        @Override
        public void onServicesDiscovered(BluetoothGatt g, int status) {
            BluetoothGattService service = g.getService(TileGatt.SERVICE);
            if (service == null) {
                fail("Not a Tile (no 0xFEED service)");
                return;
            }
            command = service.getCharacteristic(TileGatt.MEP_COMMAND);
            BluetoothGattCharacteristic response = service.getCharacteristic(TileGatt.MEP_RESPONSE);
            if (command == null || response == null) {
                fail("This tile does not offer the MEP characteristics (very old firmware?)");
                return;
            }
            g.setCharacteristicNotification(response, true);
            BluetoothGattDescriptor cccd = response.getDescriptor(TileGatt.CCCD);
            if (cccd == null) {
                fail("Tile response characteristic has no notification descriptor");
                return;
            }
            writeDescriptor(g, cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
        }

        @Override
        public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor d, int status) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                fail("Could not enable notifications (status " + status + ")");
                return;
            }
            session = new TileSession(tile.authKey(), tile.tdtConfig());
            handle(session.start());
        }

        @Override
        public void onCharacteristicWrite(BluetoothGatt g, BluetoothGattCharacteristic c, int status) {
            writing = false;
            if (status != BluetoothGatt.GATT_SUCCESS) {
                fail("Write failed (status " + status + ")");
                return;
            }
            pump();
        }

        @Override
        public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c, byte[] value) {
            received(value);
        }

        @Override
        @SuppressWarnings("deprecation")
        public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c) {
            // Android 12: the value-carrying overload above does not exist yet.
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) received(c.getValue());
        }
    };

    private void received(byte[] value) {
        if (debug()) Log.d(TAG, tile.id() + " RX " + Bytes.hex(value));
        handle(session.receive(value));
    }

    private void handle(List<TileEvent> list) {
        for (TileEvent e : list) {
            if (debug()) Log.d(TAG, tile.id() + " " + e);
            if (e instanceof TileEvent.Write) {
                writes.add(((TileEvent.Write) e).bytes);
                pump();
                continue;
            }
            if (e instanceof TileEvent.Failure) {
                fail(((TileEvent.Failure) e).message);
                return;
            }
            events.accept(e);
            if (e == TileEvent.Simple.AUTHENTICATED && onReady != null) {
                Runnable r = onReady;
                onReady = null;
                r.run();
            }
        }
    }

    private void pump() {
        if (writing || writes.isEmpty() || gatt == null || closed) return;
        byte[] next = writes.poll();
        writing = true;
        boolean ok;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ok = gatt.writeCharacteristic(command, next, BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE)
                    == BluetoothGatt.GATT_SUCCESS;
        } else {
            ok = legacyWrite(next);
        }
        if (!ok) {
            writing = false;
            fail("Could not queue a Bluetooth write");
        }
    }

    @SuppressWarnings("deprecation")
    private boolean legacyWrite(byte[] value) {
        command.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE);
        command.setValue(value);
        return gatt.writeCharacteristic(command);
    }

    @SuppressWarnings("deprecation")
    private static void writeDescriptor(BluetoothGatt g, BluetoothGattDescriptor d, byte[] value) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            g.writeDescriptor(d, value);
        } else {
            d.setValue(value);
            g.writeDescriptor(d);
        }
    }

    private void fail(String message) {
        if (closed) return;
        events.accept(new TileEvent.Failure(message));
        close();
    }

    /** Protocol logging (never the key): {@code adb shell setprop log.tag.Linoleum DEBUG}. */
    private static boolean debug() {
        return Log.isLoggable(TAG, Log.DEBUG);
    }
}
