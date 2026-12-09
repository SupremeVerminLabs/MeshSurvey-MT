# Active probes (MeshCore like MeshMapper; Meshtastic traceroute and private-channel ping): design

**Why:** passive logging shows what a radio hears; the owner wants two-way coverage like MeshMapper's Hybrid mode, for
MeshCore and Meshtastic.

**Owner decisions (2026-12-08):**
- MeshCore TX pings go on `#wardriving`; the app adds that channel to a free slot after asking, never overwriting a slot.
- Ping text is anonymous by default ("MS:<random tag>"); optional coordinates, as in MeshMapper.
- Manual buttons plus Hybrid auto.
- Meshtastic pings use the app's own private channel "meshsurvey" (random 256-bit key) so no one else reads them.
- Meshtastic: traceroute to a chosen node, or a channel ping whose result is only "repeated or not" (the firmware's implicit
  ACK does not say who repeated it).

**Approaches considered:** (1) follow MeshMapper's documented protocol (chosen: interoperable with the existing #wardriving
mesh practice); (2) MeshCore direct messages to known repeaters (needs contacts and keys per repeater, floods less but tests
less); (3) Meshtastic range-test or public-channel messages (rejected by the owner: would land in other people's chats).

**MeshCore (wiki.meshmapper.net/app_how_it_works, MeshCore companion_radio/MyMesh.cpp):** TX ping = CMD_SEND_CHANNEL_TXT_MSG
on the #wardriving slot; echoes = GRP_TXT packets with a path, channel hash 129, decrypting (AES-128-ECB) to our tag within
5 s; 1-hop credited to that repeater, multi-hop to the last repeater, best SNR kept. Discovery = CMD_SEND_CONTROL_DATA 0x80
with filter repeaters|rooms, answers via PUSH_CONTROL_DATA within 7 s. Trace = CMD_SEND_TRACE_PATH zero-hop, PUSH_TRACE_DATA.

**Safeguards:** RadioClient accepts only these frames (pings must start "MS:", SET_CHANNEL only #wardriving into a slot the
app saw empty, Meshtastic broadcasts only on the "meshsurvey" channel, traceroute to one other node); every send carries a
TxPermit (RX-only and Stop drop queued sends); experimental switch; 5 s between probes, 30 s between flood pings in Hybrid
and between traceroutes; Hybrid ends after 2 h, 30 min without a new square, or 1000 probes. Results stay in the local
database (probe table, deleted with their session); nothing is uploaded to MeshMapper.

**Claude's calls:** 300 m Hybrid squares with a discovery 12 s after each MeshCore ping; Meshtastic Hybrid adds a traceroute per
square when a target is set; MAC not required for own-ping matching (random 32-bit tag); repeater IDs shown as 1-byte prefixes.

**Not done / unverified:** no hardware run yet; MeshCore MAC derivation and multi-byte path hashes are unverified on real
radios; probes are not part of community uploads or exports yet.
