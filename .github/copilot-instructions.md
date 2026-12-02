# Notes for AI agents (Claude, Copilot, …)

Read these before changing anything.

## Decisions belong to humans

Architecture decisions are recorded as MADR files in `docs/decisions/`
([ADR-0001](docs/decisions/0001-record-decisions-as-madr-humans-decide.md)).

* You may **draft** an ADR, always with `status: proposed` and an empty
  `decision-makers`.
* You must **never** set or change an ADR's status to accepted / rejected /
  deprecated / superseded, and never add yourself to `decision-makers`.
* If your change depends on a proposed ADR, say so in the PR description.

## Hard rules (ADR-0002)

* No network access in normal operation. Nothing may phone home, check for
  updates, load remote fonts/images, or send telemetry.
* The only network code is the optional, user-triggered Tile-account import in
  `core/.../api/`. Never call it automatically.
* The Android app must not declare `android.permission.INTERNET`.
* Never commit real tile auth keys, account credentials or tokens, including
  in tests and fixtures. Use obviously fake values.

## Layout

* `core/` — plain Java 17 (also runs on Android). No Android or GTK imports.
* `gtk/` — GTK 4 desktop app via java-gi, Java 25.
* `android/` — Android app, Material Components.
* `docs/protocol.md` — what we know about Tile's BLE protocol, with sources.

## Workflow

* Work is tracked in GitHub issues; changes land through PRs that reference them.
* `./gradlew build` builds and tests everything (`:android` only when an Android SDK is configured).
