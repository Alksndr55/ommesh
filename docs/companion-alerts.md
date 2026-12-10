# Companion sound and light in Native Android Dev

The phone's Notifications settings are separate. **Settings → This radio → Companion sound and light** controls the attached radio. It requires a live, ready companion that negotiated MCRS alerts. Standard firmware can still use the app and receives no alert commands.

| Local command | Introduced capability | Scope |
| --- | --- | --- |
| MCRS 0x06 | 18 | GET/SET/TEST/SILENCE (0–3); v1 profile or T096 v2 external LED when bit 19 is present |
| MCRS 0x07 | 21 | Optional, short-lived focus lease on direct BLE; only the currently open DM buzzer can be muted |
| MCRS 0x08 | 22 | Optional offline timer on firmware that already advertises it; no experimental mailbox dependency in this Android change |

Bit 20 enables the Tiny pattern label only on verified T096. Unknown/unsupported platforms never inherit the T096's pin map. The approved schematic is local, with an explicit optional SPI-flash warning. New external pin maps require their own verified board revision, drawable and capability coverage.

Writes are explicit and use the existing single physical request queue. Profile and optional timer each confirm with their own GET; success of one does not imply the other. The page retains unsaved edits if a reply is absent or unverified. Preview doesn't save and follows the selected draft; the header buzzer switch saves only its change to the verified configuration, leaving LED settings untouched. It never guesses an unknown dual-output wiring mode. No channels, contacts, keys or LoRa parameters change.

If supplied by firmware, the offline timer reminds while a qualifying message is still waiting for retrieval, not until it is read by a person. The app preserves standard message retrieval; the private experimental MCRS 0x09 and SQLite mailbox path are outside this change. Only enable new capability bits in a coordinated firmware release after checking existing clients.

The protocol codec is in meshcore-protocol::alerts; native session operations validate each requested schema and match responses to the active link. This proposal includes no Lab package ID, custom signing or update-channel changes.
