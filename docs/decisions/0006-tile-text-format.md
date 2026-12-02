---
status: proposed
date: 2026-12-01
decision-makers:
---

# Text format for sharing and storing a tile

## Context and Problem Statement

ADR-0004 shares tiles as QR codes containing text that the user pastes into
the other app. We need that text format. Storing tiles locally needs a format
too, and reusing the same one keeps things simple.

## Considered Options

* JSON, base64-encoded
* A URI with query parameters: `linoleum:tile?v=1&…`

## Decision Outcome

Proposed option: **a URI**, one tile per line:

```
linoleum:tile?v=1&name=Keys&id=0123456789abcdef&key=<base64url, 16 bytes>&tdt=<base64url>&mac=AA:BB:CC:DD:EE:FF
```

| Param | Kind | Meaning |
|---|---|---|
| `v` | — | format version, `1` |
| `name` | name | display name, percent-encoded UTF-8 |
| `id` | public | 8-byte Tile ID, 16 lowercase hex chars |
| `mac` | public | optional last-known Bluetooth address |
| `model`, `fw` | public | optional, informational |
| `key` | **private** | 16-byte auth key, base64url without padding |
| `tdt` | private | optional TDT (button) config from Tile's cloud, base64url |

Unknown parameters are ignored, so later versions can add fields.
Local storage is a text file with one such line per tile, readable only by the user.

### Consequences

* Good, because it needs no JSON library in `core/` (which also runs on Android).
* Good, because it is short enough for a small QR code and readable when pasted.
* Bad, because the secret is in plain text; the file and QR must be treated like a password.

## More Information

Drafted by an agent; needs a human decision (ADR-0001).
