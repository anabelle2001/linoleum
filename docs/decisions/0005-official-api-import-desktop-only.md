---
status: proposed
date: 2026-12-01
decision-makers:
---

# Put the optional Tile-account import in the desktop app only

## Context and Problem Statement

ADR-0002 allows one optional, user-initiated query of Tile's official API to
fetch tiles' identifiers and auth keys. Any app that does this needs network
access. On Android, network access is a manifest permission (`INTERNET`).

## Considered Options

* Import available in both apps
* Import available on desktop only; Android receives tiles via QR/text (ADR-0004)

## Decision Outcome

Proposed option: **desktop only**. The API client lives in `core/` (so it is
testable and reusable) but only `gtk/` wires it up. The Android manifest does
**not** declare `android.permission.INTERNET`, so the OS itself guarantees the
Android app cannot reach the network.

### Consequences

* Good, because "the Android app never goes online" is enforced by Android, not just by our code.
* Bad, because an Android-only user needs a desktop (or the auth keys from elsewhere) once.

## More Information

Drafted by an agent; needs a human decision (ADR-0001).
