package io.github.anabelle2001.linoleum.gtk.bluez;

import io.github.anabelle2001.linoleum.core.Bytes;
import io.github.anabelle2001.linoleum.core.TileGatt;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import org.gnome.gio.BusType;
import org.gnome.gio.DBusCallFlags;
import org.gnome.gio.DBusConnection;
import org.gnome.gio.DBusSignalFlags;
import org.gnome.glib.Variant;
import org.javagi.base.GErrorException;

/**
 * The subset of BlueZ's D-Bus API Linoleum needs (ADR-0007, proposed), on the
 * system bus through GIO. Signals arrive on the thread that created this object
 * (the GTK main loop); {@link #call} is blocking and safe from worker threads.
 */
public final class Bluez {
    static final String BUS = "org.bluez";
    static final String OBJECT_MANAGER = "org.freedesktop.DBus.ObjectManager";
    static final String PROPERTIES = "org.freedesktop.DBus.Properties";
    static final String ADAPTER = "org.bluez.Adapter1";
    static final String DEVICE = "org.bluez.Device1";
    static final String CHARACTERISTIC = "org.bluez.GattCharacteristic1";
    static final String FEED = TileGatt.SERVICE.toString();

    /** What we know about one advertising Tile. Mutated on the main thread only. */
    public static final class Device {
        public final String path;
        public String address;
        public Integer rssi;
        public byte[] feedServiceData;
        public long lastSeenMillis;

        Device(String path) {
            this.path = path;
        }
    }

    private final DBusConnection bus;
    private final String adapterPath;
    private final Map<String, Device> devices = new ConcurrentHashMap<>();
    private final List<Consumer<Device>> deviceListeners = new CopyOnWriteArrayList<>();
    private final Map<String, BiConsumer<String, Variant>> propertyWatchers = new ConcurrentHashMap<>();

    public Bluez() throws IOException {
        try {
            bus = org.gnome.gio.Gio.busGetSync(BusType.SYSTEM, null);
        } catch (GErrorException e) {
            throw new IOException("Cannot reach the system D-Bus: " + e.getMessage(), e);
        }
        String adapter = null;
        Variant objects = call("/", OBJECT_MANAGER, "GetManagedObjects", null, 10_000).getChildValue(0);
        for (long i = 0; i < objects.nChildren(); i++) {
            Variant entry = objects.getChildValue(i);
            String path = entry.getChildValue(0).getString(null);
            Variant ifaces = entry.getChildValue(1);
            if (adapter == null && ifaces.lookupValue(ADAPTER, null) != null) adapter = path;
            Variant dev = ifaces.lookupValue(DEVICE, null);
            if (dev != null) updateDevice(path, dev, false);
        }
        if (adapter == null) throw new IOException("No Bluetooth adapter found (is bluetoothd running?)");
        adapterPath = adapter;

        bus.signalSubscribe(BUS, OBJECT_MANAGER, "InterfacesAdded", null, null, DBusSignalFlags.NONE,
                (c, sender, path, iface, signal, params) -> {
                    Variant dev = params.getChildValue(1).lookupValue(DEVICE, null);
                    if (dev != null) updateDevice(params.getChildValue(0).getString(null), dev, true);
                });
        bus.signalSubscribe(BUS, PROPERTIES, "PropertiesChanged", null, null, DBusSignalFlags.NONE,
                (c, sender, path, iface, signal, params) -> {
                    String changedIface = params.getChildValue(0).getString(null);
                    Variant changed = params.getChildValue(1);
                    if (DEVICE.equals(changedIface)) updateDevice(path, changed, true);
                    BiConsumer<String, Variant> w = propertyWatchers.get(path);
                    if (w != null) w.accept(changedIface, changed);
                });
    }

    public String adapterPath() {
        return adapterPath;
    }

    /** Ask BlueZ to scan for 0xFEED advertisers, reporting every advertisement. */
    public void startScan() throws IOException {
        Variant filter = parse("({'UUIDs': <['" + FEED + "']>, 'Transport': <'le'>, 'DuplicateData': <true>},)");
        call(adapterPath, ADAPTER, "SetDiscoveryFilter", filter, 10_000);
        // BlueZ can be slow to answer right after another client stopped scanning: retry once.
        for (int attempt = 1; ; attempt++) {
            try {
                call(adapterPath, ADAPTER, "StartDiscovery", null, 15_000);
                return;
            } catch (IOException e) {
                if (e.getMessage().contains("InProgress")) return;
                if (attempt >= 2) throw e;
            }
        }
    }

    public void stopScan() {
        try {
            call(adapterPath, ADAPTER, "StopDiscovery", null, 5_000);
        } catch (IOException ignored) {
            // not scanning
        }
    }

    public void onDevice(Consumer<Device> listener) {
        deviceListeners.add(listener);
    }

    public List<Device> devices() {
        return new ArrayList<>(devices.values());
    }

    /** Receive PropertiesChanged(interface, changed) for one object path. */
    void watchProperties(String path, BiConsumer<String, Variant> watcher) {
        if (watcher == null) propertyWatchers.remove(path);
        else propertyWatchers.put(path, watcher);
    }

    private void updateDevice(String path, Variant props, boolean fresh) {
        Variant uuids = props.lookupValue("UUIDs", null);
        Variant serviceData = props.lookupValue("ServiceData", null);
        Device d = devices.get(path);
        if (d == null) {
            boolean isTile = false;
            if (uuids != null) for (String u : uuids.getStrv()) isTile |= FEED.equalsIgnoreCase(u);
            if (serviceData != null) isTile |= serviceData.lookupValue(FEED, null) != null;
            if (!isTile) return;
            d = new Device(path);
            devices.put(path, d);
        }
        Variant address = props.lookupValue("Address", null);
        if (address != null) d.address = address.getString(null).toUpperCase(Locale.ROOT);
        Variant rssi = props.lookupValue("RSSI", null);
        if (rssi != null) d.rssi = (int) rssi.getInt16();
        if (serviceData != null) {
            Variant feed = serviceData.lookupValue(FEED, null);
            if (feed != null) d.feedServiceData = feed.getDataAsBytes();
        }
        if (fresh && (rssi != null || serviceData != null)) d.lastSeenMillis = System.currentTimeMillis();
        for (Consumer<Device> l : deviceListeners) l.accept(d);
    }

    /** Blocking method call on {@code org.bluez}. */
    Variant call(String path, String iface, String method, Variant args, int timeoutMs) throws IOException {
        try {
            return bus.callSync(BUS, path, iface, method, args, null, DBusCallFlags.NONE, timeoutMs, null);
        } catch (GErrorException e) {
            throw new IOException(method + ": " + e.getMessage(), e);
        }
    }

    Variant getProperty(String path, String iface, String name) throws IOException {
        return call(path, PROPERTIES, "Get", parse("('" + iface + "', '" + name + "')"), 5_000)
                .getChildValue(0).getVariant();
    }

    /** All object paths below {@code prefix} implementing {@code iface}, with their properties. */
    Map<String, Variant> objectsUnder(String prefix, String iface) throws IOException {
        Map<String, Variant> out = new java.util.LinkedHashMap<>();
        Variant objects = call("/", OBJECT_MANAGER, "GetManagedObjects", null, 10_000).getChildValue(0);
        for (long i = 0; i < objects.nChildren(); i++) {
            Variant entry = objects.getChildValue(i);
            String path = entry.getChildValue(0).getString(null);
            if (!path.startsWith(prefix + "/")) continue;
            Variant props = entry.getChildValue(1).lookupValue(iface, null);
            if (props != null) out.put(path, props);
        }
        return out;
    }

    static Variant parse(String text) {
        try {
            return Variant.parse(null, text, null, null);
        } catch (GErrorException e) {
            throw new IllegalArgumentException("bad GVariant text: " + text, e);
        }
    }

    /** {@code (ay a{sv})} for GattCharacteristic1.WriteValue. */
    static Variant writeArgs(byte[] value, String type) {
        StringBuilder sb = new StringBuilder("(@ay [");
        for (int i = 0; i < value.length; i++) {
            if (i > 0) sb.append(", ");
            sb.append("byte 0x").append(Bytes.hex(new byte[] {value[i]}));
        }
        return parse(sb.append("], {'type': <'").append(type).append("'>})").toString());
    }
}
