---
status: accepted
date: 2026-12-01
decision-makers: anabelle2001
---

# Share a tile between devices as a QR code; paste, don't scan

## Context and Problem Statement

A tile's secrets only need to be obtained once (ADR-0002), but every device
that should ring the tile needs them. We need an offline way to move a tile
from one device to another.

## Decision Outcome

* Each tile can be serialized — **name, public info, private info** — into a
  single text string, displayed as a QR code.
* The apps do **not** need a built-in QR scanner. The user scans with any
  third-party scanner and copy/pastes the text into an "Add tile from text" field.

### Consequences

* Good, because no camera permission or scanner library is needed.
* Bad, because the QR code contains the tile's secret auth key; anyone who
  scans it can ring/control that tile. The UI must warn about this.

## More Information

The exact text format is proposed separately in ADR-0006.
