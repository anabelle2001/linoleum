---
status: proposed
date: 2026-12-01
decision-makers:
---

# Desktop Bluetooth through BlueZ's D-Bus API using java-gi's GIO

## Context and Problem Statement

The GTK app must scan for, connect to, and exchange GATT messages with tiles
on Linux. Java has no standard Bluetooth API.

## Considered Options

* BlueZ D-Bus API via GIO's `GDBus` (already available through java-gi)
* `dbus-java` + `bluez-dbus` third-party libraries
* A native helper process (e.g. Python + bleak) spoken to over stdin/stdout

## Decision Outcome

Proposed option: **GDBus via java-gi**. BlueZ (`org.bluez`) is the standard
Linux Bluetooth stack; GIO's D-Bus client is already a dependency of the GTK
app and integrates with the GTK main loop, so no extra library or process is
needed.

### Consequences

* Good, because no new dependencies; callbacks arrive on the GTK main loop.
* Bad, because we hand-write the small subset of the BlueZ API we use
  (`Adapter1`, `Device1`, `GattCharacteristic1`, `ObjectManager`).

## More Information

Drafted by an agent; needs a human decision (ADR-0001). Requires `bluetoothd`
running and the user allowed to use it (the default on desktop distros).
