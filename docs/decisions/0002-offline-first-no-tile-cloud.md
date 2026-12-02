---
status: accepted
date: 2026-12-01
decision-makers: anabelle2001
---

# Work fully offline; talk to Tiles directly over Bluetooth LE

## Context and Problem Statement

Tile's official app has become worse ("enshittified") and depends on Tile's
cloud. Owners of existing Tile trackers want to keep using them — find, ring,
see when they are nearby — without the official app and without the internet.

## Considered Options

* Wrap Tile's cloud API
* Speak Tile's Bluetooth LE protocol directly, with no network access during normal use

## Decision Outcome

Chosen option: speak BLE directly. The apps must:

* never contact the internet during normal operation;
* keep working with no network connection at all;
* work with real, existing Tile hardware (not just simulators).

The one exception is an **explicit, user-initiated, optional** import that
queries Tile's official API once to fetch a tile's identifiers and auth key
(requested by the owner). It must never run automatically.

### Consequences

* Good, because the apps keep working if Tile's cloud changes or disappears.
* Bad, because ringing needs each tile's secret auth key, which has to be
  obtained once (official API import, or from a backup of the official app).

## More Information

Where the API import lives (desktop only, or both apps) is a separate decision:
see ADR-0005.
