# Reticulum event export, version 1 (import only)

Reticulum has no standard event export, so MeshSurvey reads a small format of its own. **MeshSurvey does not produce this
file and never talks to Reticulum itself**: no RNode USB control, no serial port, no Android radio control, no LXMF, no network
join. A separate exporter (an announce handler running on the user's own Reticulum instance) would write it; that exporter
is its own piece of work and is not built yet. Until it exists, the importer is tested with hand-written files only.

Settings > Data > Import Reticulum event export reads it.

## Format
UTF-8 text, one JSON object per line. Unknown fields are ignored, so later exporters can add fields without breaking older
apps. A file whose `version` is higher than the app knows is refused with a message, not half read.

Line 1, the header:

```json
{"format":"meshsurvey.reticulum.events","version":1,"rns_version":"1.0.0","exporter":"name 0.1",
 "interfaces":[{"name":"RNode UHF","type":"RNodeInterface"},{"name":"Testnet","type":"TCPClientInterface"}]}
```

- `interfaces`: every interface of the instance, by the name and `type` it has in the Reticulum config. The exporter takes
  these from the running instance, so the radio claim rests on the instance's own configuration.

Every further line is one event. Only announces are read; other `type`s are counted and skipped:

```json
{"type":"announce","time":"2026-12-01T10:15:00Z","destination":"5245a8efe1788c6a1cd36144a270e13b","aspect":"lxmf.delivery",
 "name":"optional display name","interface":"RNode UHF","hops":1,"rssi":-73,"snr":12.0,"packet_hash":"…"}
```

- `time` (RFC 3339) or `unix` (seconds, may have a fraction); `destination`: 32 hex characters.
- `aspect`, `name`: only what the exporter is allowed to record (permitted announce metadata). Raw app data is not carried.
- `interface`: the receiving interface's name from the header. `hops`, `rssi`, `snr`: as Reticulum reports them; leave them
  out when unknown, never write a guess.
- `packet_hash`: optional; when present it identifies the announce, so two interfaces hearing it give one event.

## What becomes an RF claim
An announce counts as heard over the air only when its `interface` is declared in the header with a radio type
(`RNodeInterface`, `RNodeMultiInterface`, `KISSInterface`, `AX25KISSInterface`). Everything else, including an interface the
header does not list, is kept as "not over the air": its RSSI and SNR are dropped and it never reaches a map layer. A radio
announce is placed on the map only when this device's own MeshSurvey GPS track has a point within 30 seconds of it.
