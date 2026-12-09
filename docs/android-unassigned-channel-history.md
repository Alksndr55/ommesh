# Native Android: unassigned channel history (design, not yet implemented)

A channel name or slot is not its identity. The same radio can reuse a slot for a different channel. The Dev app currently groups history by slot; the contextual notice does not separate old conversations or change queues, backups, or radio traffic.

## Why not move the old rows yet?

- Channel messages read from a companion inbox identify a slot, not the key used when the radio received the message. A current channel read cannot retrospectively identify a buffered message.
- The local outbox can remember an intended channel fingerprint. That is not evidence that every other row in this slot belongs to that channel. An intended recipient and confirmed transmission are different facts.
- [History v1](history-format.md) represents a channel message with its channel **secret**. It has no representation for an unassigned slot. The existing writer looks up the current slot when exporting. Sending unknown rows through that path can label old text as belonging to the current channel. Using another conversation ID without changing the format would instead omit rows or fail export. Neither is lossless.

## Required changes before migrating

1. Preserve an immutable provenance for each row, scoped to the radio. Keep known channel identities separate from unassigned slot rows. A current name, timestamp, slot number, or current key is not retroactive proof. Historical v1 exports from clients which inferred keys from slots are not proof for previously ambiguous local rows.
2. Keep unassigned rows in a separate **read-only** archive for that radio and original slot. Keep IDs, order, timestamps, state, reactions, and local metadata intact. Exclude archives from sends, automatic retries, quotes, forwards, active-channel search/previews/notifications, and sharing targets. Leave deletion and disk retention unchanged during migration.
3. For new traffic, assign an identity only when evidence ties the message to that radio/channel configuration. Preserve unknown incoming rows without borrowing the slot's current key. If the companion cannot report receipt-time identity, make the limitation explicit instead of guessing. A rename with the same key is not a new identity; rekeying is.
4. Introduce a versioned archive representation readable by export, backup, import and restore before moving any row. Keep v1 import for existing files, and do not silently produce a v1 file that loses or mislabels archived rows. An old reader must reject a newer format it cannot restore. No synthetic public keys or channel secrets.
5. Roll out import/export and activity guards first, then an atomic, idempotent local migration. Validate fresh and legacy databases, interrupted migration, duplicate import/restore, rename, rekey, reused slots on different radios, delayed inbox drain, and unavailable channel info. Verify unchanged original IDs, timestamps, archive counts and read-only state after reopen.
