# Tile Bluetooth LE protocol — what Linoleum relies on

Collected from public sources (December 2026). Confidence tags:
**[SPEC]** Tile's own `toa.h`/`tile_lib.h` shipped in Nordic's nRF5 SDK 16/17 ·
**[MULTI]** several independent implementations that ring real tiles agree ·
**[CODE]** one working implementation · **[INFER]** inferred.

## Sources

* Tile's TOA headers in the nRF5 SDK: <https://github.com/lab11/nrf52x-base/tree/master/sdk/nrf5_sdk_16.0.0/external/tile>
* node-tile (TypeScript, MIT): <https://github.com/lesleyxyz/node-tile> — the original reverse engineering
* tile-wear (Kotlin/JVM, MIT): <https://github.com/colonelpanic8/tile-wear> — byte-for-byte trace of a real Tile Pro 2024
* tile-ble-ha (Python, MIT): <https://github.com/jose1711/tile-ble-ha> — rotating privateId, verified on 5 tiles
* python-tile-ble (MIT): <https://github.com/joostlek/python-tile-ble>, hatile: <https://github.com/jeremad/hatile>
* Kumar, Raymaker, Specter, *Security and Privacy Analysis of Tile's Location Tracking Protocol*, USENIX Security 2026, <https://arxiv.org/abs/2510.00350>

Linoleum's `core/` protocol code is an independent Java implementation informed
by these, in particular the handshake order of node-tile and tile-wear (both MIT).

## Advertising

* Service UUID **0xFEED** = activated tile; **0xFEEC** = unactivated ("shipping mode"). [SPEC]
* Service data under 0xFEED (newer firmware): `version(1) flags(1) privateId(8)`;
  version 0 = old tile (no privateId), version 2 = rotating privateId. [CODE, verified live]
* Rotating privateId [CODE, verified live]:
  ```
  H(key, msg) = HMAC-SHA256(key, msg zero-padded/truncated to 32 bytes)
  seed      = H(authKey, tileId[8] || "identity")[0:16]
  privateId = H(seed, uint32_LE(ctr))[0:8]       ctr = 0..8640 (15-min steps, 90 days)
  ```
* MAC address: on older tiles the MAC is the first 6 bytes of the tile ID (sometimes
  with the top two bits set). Newer firmware (59.x, 2024) uses random MACs — match by
  privateId instead. [CODE/INFER]

## GATT

| UUID | Use |
|---|---|
| service `0000feed-0000-1000-8000-00805f9b34fb` | Tile service |
| `9d410018-35d6-f4dd-ba60-e7bd8dc491c0` | MEP command — write without response, ≤ 20 bytes |
| `9d410019-35d6-f4dd-ba60-e7bd8dc491c0` | MEP response — enable notifications first |
| `9d410007-35d6-f4dd-ba60-e7bd8dc491c0` | Tile ID (8 bytes), newer tiles only |

Only one central can be connected at a time — close the official app first.

## Framing

```
connectionless (CID 0):  00 | token[4] | TOA_CMD | payload
channel:                 CID | TOA_CMD | payload | MIC[4]
```

`token` is 4 random bytes per connection; responses carry it (or `FF FF FF FF`).

## Handshake (minimal form; the full app-like form adds TDI/TDG/TCU/TIME…)

1. `00 tok 13 01` … TDI (tile data information): availability bitmask, then `13 02..05` for id, firmware, model, hardware. Optional.
2. `00 tok 14 randA[14]` AUTHENTICATE → `00 tok 15 randT[10] sresT[4]`.
3. `00 tok 10 randA[14]` OPEN_CHANNEL → `00 tok 12 cid randT2[13]`.
4. Session key: `K = H(authKey, randA[14] || randT2[13] || cid || token[4])[0:16]` [MULTI]
5. App→tile MIC: `nonceA += 1; MIC = H(K, int64_LE(nonceA) || 0x01 || len(msg) || msg)[0:4]` where `msg = TOA_CMD || payload`.
   Tile→app MIC: same with `0x00` and the tile's own counter `nonceT`. [MULTI; verified in tile-wear's trace]
6. `cid 12 13 MIC` READY (our max payload 19) → `cid 01 mps feat0 feat1 feat2 nonceB[4] [feat3…] MIC`.
7. Optional setup (TFC/TDG, PPM, ADV_INT, TCU, TDT, TIME, song map) as in tile-wear.

Feature bits [SPEC]: byte0 b2 TDT, b3 SONG, b4 PPM, b5 ADV_INT · byte1 b2 TDG, b4 TCU, b5 TIME · byte2 b0 TFC, b1 TPS.
Byte "3" (after the 4-byte nonce) b1 = TSD, song duration [CODE].

## Ring / stop

```
play:  cid 05 02 01 <strength 01..03> [seconds, only if TSD] MIC     → cid 07 02 …
stop:  cid 05 03 MIC                                                  → cid 07 03 …   [CODE, inferred]
```

Keep-alive: answer `cid 0A 03 …` (TKA check) with `cid 08 03 MIC`, or the tile
closes the channel with reason 2.

## Button

After sending the TDT config (`cid 04 01 <config>`; config comes from the cloud
field `firmware.expected_tdt_cmd_config`), a connected tile notifies
`cid 06 02 <type>`: `00` single press, `02` double press. [CODE, node-tile only]

## Auth key

Each tile's 16-byte auth key is returned (base64) by Tile's cloud as
`result.auth_key` from `GET https://production.tile-api.com/api/v1/tiles/{tile_id}`
after logging in (see `core/.../api/TileCloudClient.java`). It does not rotate.
