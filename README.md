<p align="center"><img src="data/icons/hicolor/scalable/apps/io.github.anabelle2001.Linoleum.svg" width="128" alt=""></p>

# Linoleum

Find and ring your **Tile** Bluetooth trackers **without Tile's app and
without the internet**. A GTK 4 desktop app and a Material Android app,
sharing one Java core.

> Status: early development. Not affiliated with Tile or Life360.

## Why

Tile's official app has gone downhill and depends on Tile's cloud. The
trackers themselves are plain Bluetooth LE devices. Linoleum talks to them
directly, entirely offline ([ADR-0002](docs/decisions/0002-offline-first-no-tile-cloud.md)).

## How it works

* **Nearby / signal strength:** works for any Tile, no setup.
* **Ring:** each tile only obeys a device that knows its secret **auth key**.
  You get the key once, either:
  * with the optional **Import from Tile account** button in the desktop app
    (the only thing in Linoleum that ever goes online, and only when you press it), or
  * from another device that already has it.
* **Move tiles between devices:** any tile can be shown as a **QR code**. Scan
  it with any QR scanner app and paste the text into *Add tile from text*.
  The QR code contains the tile's secret — treat it like a password.

## Building

Requirements: JDK 25, GTK 4 (`libgtk-4-1`), BlueZ. For Android: an Android SDK
(`ANDROID_HOME` or `local.properties`).

```bash
./gradlew build            # everything (Android only if an SDK is configured)
./gradlew :gtk:run         # run the desktop app
./gradlew :android:installDebug   # install on a connected phone
```

## Documentation

* [Architecture decisions](docs/decisions/) — decided by humans only ([ADR-0001](docs/decisions/0001-record-decisions-as-madr-humans-decide.md))
* [Tile BLE protocol notes](docs/protocol.md)
* [Notes for AI agents](AGENTS.md)
