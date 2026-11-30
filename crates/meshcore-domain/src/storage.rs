//! Sans-IO unified storage protocol, delta coalescing buffer, and chunked
//! IndexedDB save planner.
//!
//! Shared across native SQLite shells (`meshcore-core` for Android/iOS/Desktop)
//! and Web IndexedDB (`meshcore-wasm`). Zero I/O, zero clocks, zero extra crates.

use std::collections::BTreeMap;

use serde::{Deserialize, Serialize};

/// Number of messages per IndexedDB part (~100 KB per part).
/// Matches `PART` in `apps/web/src/lib/historyParts.ts`.
pub const HISTORY_PART_SIZE: usize = 200;

/// Default threshold of buffered message operations before triggering a flush.
/// Matches `BUFFERED_FLUSH_THRESHOLD` in `crates/meshcore-core/src/session_ffi.rs`.
pub const DEFAULT_BUFFERED_FLUSH_THRESHOLD: usize = 256;

/// Serialized message payload paired with its primary key and conversation key.
#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct StoredMessageBlob {
    pub id: String,
    pub conversation: String,
    pub payload_json: String,
}

/// Atomic storage operation emitted by the sans-IO data layer and executed by
/// platform adapters (SQLite transaction or IndexedDB transaction).
#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(tag = "op", rename_all = "camelCase", rename_all_fields = "camelCase")]
pub enum StorageOp {
    PutMeta {
        meta_json: String,
    },
    UpsertMessage {
        id: String,
        conversation: String,
        payload_json: String,
    },
    UpdateMessage {
        id: String,
        conversation: String,
        payload_json: String,
    },
    DeleteMessages {
        ids: Vec<String>,
    },
    ClearConversation {
        conversation: String,
    },
    SetUnread {
        conversation: String,
        count: u32,
    },
    PutExtra {
        key: String,
        value_json: String,
    },
    DeleteExtra {
        key: String,
    },
    ReplaceAll {
        meta_json: String,
        messages: Vec<StoredMessageBlob>,
        unread: BTreeMap<String, u32>,
    },
    ForgetRadio {
        radio_key: String,
    },
}

#[derive(Clone, Debug, PartialEq, Eq)]
struct ReplaceAllState {
    meta_json: String,
    messages: Vec<StoredMessageBlob>,
    unread: BTreeMap<String, u32>,
}

/// Generic sans-IO coalescing buffer for storage operations.
///
/// Coalesces repeated metadata writes, message upserts/updates/deletes,
/// conversation clears, unread counts, extras, full replacements, and radio
/// forgets, then drains them in a safe atomic execution order.
#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct StorageBuffer {
    forget_radio: Option<String>,
    replace_all: Option<ReplaceAllState>,
    meta_json: Option<String>,
    upserts: Vec<StoredMessageBlob>,
    updates: Vec<StoredMessageBlob>,
    deleted_ids: Vec<String>,
    cleared_conversations: Vec<String>,
    unread: BTreeMap<String, u32>,
    extras_put: BTreeMap<String, String>,
    extras_delete: Vec<String>,
}

impl StorageBuffer {
    pub fn new() -> Self {
        Self::default()
    }

    pub fn is_empty(&self) -> bool {
        self.forget_radio.is_none()
            && self.replace_all.is_none()
            && self.meta_json.is_none()
            && self.upserts.is_empty()
            && self.updates.is_empty()
            && self.deleted_ids.is_empty()
            && self.cleared_conversations.is_empty()
            && self.unread.is_empty()
            && self.extras_put.is_empty()
            && self.extras_delete.is_empty()
    }

    /// Number of buffered message-level operations (upserts + updates + deletes).
    pub fn pending_message_ops(&self) -> usize {
        self.upserts.len() + self.updates.len() + self.deleted_ids.len()
    }

    /// Returns `true` when the buffer has urgent/destructive ops (forget,
    /// replace-all, deletes, conversation clears) or has reached `threshold`
    /// buffered message operations. Always `false` when empty.
    pub fn should_flush(&self, threshold: usize) -> bool {
        if self.is_empty() {
            return false;
        }
        self.forget_radio.is_some()
            || self.replace_all.is_some()
            || !self.deleted_ids.is_empty()
            || !self.cleared_conversations.is_empty()
            || self.pending_message_ops() >= threshold
    }

    /// Enqueues a [`StorageOp`], coalescing it with any pending ops.
    pub fn push(&mut self, op: StorageOp) {
        match op {
            StorageOp::PutMeta { meta_json } => {
                self.meta_json = Some(meta_json);
            }
            StorageOp::UpsertMessage {
                id,
                conversation,
                payload_json,
            } => {
                self.deleted_ids.retain(|d| d != &id);
                self.updates.retain(|m| m.id != id);
                if let Some(existing) = self.upserts.iter_mut().find(|m| m.id == id) {
                    existing.conversation = conversation;
                    existing.payload_json = payload_json;
                } else {
                    self.upserts.push(StoredMessageBlob {
                        id,
                        conversation,
                        payload_json,
                    });
                }
            }
            StorageOp::UpdateMessage {
                id,
                conversation,
                payload_json,
            } => {
                if let Some(existing) = self.upserts.iter_mut().find(|m| m.id == id) {
                    existing.conversation = conversation;
                    existing.payload_json = payload_json;
                } else if let Some(existing) = self.updates.iter_mut().find(|m| m.id == id) {
                    existing.conversation = conversation;
                    existing.payload_json = payload_json;
                } else {
                    self.updates.push(StoredMessageBlob {
                        id,
                        conversation,
                        payload_json,
                    });
                }
            }
            StorageOp::DeleteMessages { ids } => {
                for id in ids {
                    self.upserts.retain(|m| m.id != id);
                    self.updates.retain(|m| m.id != id);
                    if !self.deleted_ids.contains(&id) {
                        self.deleted_ids.push(id);
                    }
                }
            }
            StorageOp::ClearConversation { conversation } => {
                self.upserts.retain(|m| m.conversation != conversation);
                self.updates.retain(|m| m.conversation != conversation);
                self.unread.insert(conversation.clone(), 0);
                if !self.cleared_conversations.contains(&conversation) {
                    self.cleared_conversations.push(conversation);
                }
            }
            StorageOp::SetUnread {
                conversation,
                count,
            } => {
                self.unread.insert(conversation, count);
            }
            StorageOp::PutExtra { key, value_json } => {
                self.extras_delete.retain(|k| k != &key);
                self.extras_put.insert(key, value_json);
            }
            StorageOp::DeleteExtra { key } => {
                self.extras_put.remove(&key);
                if !self.extras_delete.contains(&key) {
                    self.extras_delete.push(key);
                }
            }
            StorageOp::ReplaceAll {
                meta_json,
                messages,
                unread,
            } => {
                self.meta_json = None;
                self.upserts.clear();
                self.updates.clear();
                self.deleted_ids.clear();
                self.cleared_conversations.clear();
                self.unread.clear();
                self.replace_all = Some(ReplaceAllState {
                    meta_json,
                    messages,
                    unread,
                });
            }
            StorageOp::ForgetRadio { radio_key } => {
                self.replace_all = None;
                self.meta_json = None;
                self.upserts.clear();
                self.updates.clear();
                self.deleted_ids.clear();
                self.cleared_conversations.clear();
                self.unread.clear();
                self.extras_put.clear();
                self.extras_delete.clear();
                self.forget_radio = Some(radio_key);
            }
        }
    }

    /// Drains all buffered operations in safe atomic execution order:
    /// `ForgetRadio`, `ReplaceAll`, `ClearConversation`, `DeleteMessages`,
    /// `UpsertMessage`, `UpdateMessage`, `SetUnread`, `PutMeta`,
    /// `DeleteExtra`, `PutExtra`.
    pub fn drain_ops(&mut self) -> Vec<StorageOp> {
        let mut ops = Vec::new();

        if let Some(radio_key) = self.forget_radio.take() {
            ops.push(StorageOp::ForgetRadio { radio_key });
        }

        if let Some(replace) = self.replace_all.take() {
            ops.push(StorageOp::ReplaceAll {
                meta_json: replace.meta_json,
                messages: replace.messages,
                unread: replace.unread,
            });
        }

        for conversation in self.cleared_conversations.drain(..) {
            ops.push(StorageOp::ClearConversation { conversation });
        }

        if !self.deleted_ids.is_empty() {
            ops.push(StorageOp::DeleteMessages {
                ids: std::mem::take(&mut self.deleted_ids),
            });
        }

        for blob in self.upserts.drain(..) {
            ops.push(StorageOp::UpsertMessage {
                id: blob.id,
                conversation: blob.conversation,
                payload_json: blob.payload_json,
            });
        }

        for blob in self.updates.drain(..) {
            ops.push(StorageOp::UpdateMessage {
                id: blob.id,
                conversation: blob.conversation,
                payload_json: blob.payload_json,
            });
        }

        for (conversation, count) in std::mem::take(&mut self.unread) {
            ops.push(StorageOp::SetUnread {
                conversation,
                count,
            });
        }

        if let Some(meta_json) = self.meta_json.take() {
            ops.push(StorageOp::PutMeta { meta_json });
        }

        for key in self.extras_delete.drain(..) {
            ops.push(StorageOp::DeleteExtra { key });
        }

        for (key, value_json) in std::mem::take(&mut self.extras_put) {
            ops.push(StorageOp::PutExtra { key, value_json });
        }

        ops
    }
}

/// Differential save plan for chunked IndexedDB persistence, matching
/// `apps/web/src/lib/historyParts.ts#planSave`.
#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ChunkedSavePlan {
    /// Whether the head record changed and must be written.
    pub head_changed: bool,
    /// Total number of message parts in the new layout.
    pub parts_count: usize,
    /// Indices of parts whose contents changed (or are new) and must be written.
    pub put_parts: Vec<usize>,
    /// True when the prior layout is unknown and any existing parts should be wiped.
    pub drop_all: bool,
    /// Specific trailing part indices to remove when the new layout has fewer parts.
    pub drop_parts: Vec<usize>,
}

/// Plans a minimal differential write for chunked IndexedDB storage.
///
/// Mirrors `planSave` in `apps/web/src/lib/historyParts.ts`:
/// - When `prev_part_hashes` is `None`, the prior layout is unknown: every part
///   is queued in `put_parts`, `head_changed` is `true`, and `drop_all` is `true`.
/// - When `prev_part_hashes` is `Some(prev)`, only parts whose hash differs from
///   `prev[i]` (or `i >= prev.len()`) are included in `put_parts`, and trailing
///   indices `new_part_hashes.len()..prev.len()` are returned in `drop_parts`.
/// - `head_changed` is `true` if `prev_head_json != Some(new_head_json)` or if
///   the part count changed (since the stored head carries `parts`).
pub fn plan_chunked_save(
    prev_head_json: Option<&str>,
    new_head_json: &str,
    prev_part_hashes: Option<&[u64]>,
    new_part_hashes: &[u64],
) -> ChunkedSavePlan {
    let parts_count = new_part_hashes.len();
    let mut put_parts = Vec::new();

    match prev_part_hashes {
        None => {
            put_parts.extend(0..parts_count);
            ChunkedSavePlan {
                head_changed: true,
                parts_count,
                put_parts,
                drop_all: true,
                drop_parts: Vec::new(),
            }
        }
        Some(prev) => {
            for (i, &hash) in new_part_hashes.iter().enumerate() {
                if prev.get(i) != Some(&hash) {
                    put_parts.push(i);
                }
            }
            let drop_parts = if parts_count < prev.len() {
                (parts_count..prev.len()).collect()
            } else {
                Vec::new()
            };
            let head_changed = prev_head_json != Some(new_head_json) || prev.len() != parts_count;
            ChunkedSavePlan {
                head_changed,
                parts_count,
                put_parts,
                drop_all: false,
                drop_parts,
            }
        }
    }
}

const FNV1A_64_OFFSET_BASIS: u64 = 0xcbf2_9ce4_8422_2325;
const FNV1A_64_PRIME: u64 = 0x0000_0100_0000_01b3;

/// Fast deterministic 64-bit FNV-1a hash.
pub fn hash_bytes_64(bytes: &[u8]) -> u64 {
    let mut hash = FNV1A_64_OFFSET_BASIS;
    for &b in bytes {
        hash ^= b as u64;
        hash = hash.wrapping_mul(FNV1A_64_PRIME);
    }
    hash
}

fn fnv1a_update(mut hash: u64, bytes: &[u8]) -> u64 {
    for &b in bytes {
        hash ^= b as u64;
        hash = hash.wrapping_mul(FNV1A_64_PRIME);
    }
    hash
}

/// Computes one deterministic 64-bit FNV-1a hash per chunk of `part_size` messages.
///
/// Includes message lengths as delimiters so adjacent messages cannot collide
/// across boundaries (e.g. `["ab", "c"]` vs `["a", "bc"]`).
pub fn compute_part_hashes(message_jsons: &[String], part_size: usize) -> Vec<u64> {
    if message_jsons.is_empty() {
        return Vec::new();
    }
    let chunk_size = part_size.max(1);
    message_jsons
        .chunks(chunk_size)
        .map(|chunk| {
            let mut h = FNV1A_64_OFFSET_BASIS;
            h = fnv1a_update(h, &(chunk.len() as u64).to_le_bytes());
            for msg in chunk {
                h = fnv1a_update(h, &(msg.len() as u64).to_le_bytes());
                h = fnv1a_update(h, msg.as_bytes());
            }
            h
        })
        .collect()
}

/// Number of parts to take when reassembling a history from its head and stored parts.
/// Parts past `head_parts` (left over by an interrupted write) are ignored.
/// Matches `apps/web/src/lib/historyParts.ts#assemble`.
pub fn assemble_part_indices(head_parts: usize, available_parts: usize) -> usize {
    head_parts.min(available_parts)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn upsert(id: &str, conv: &str, payload: &str) -> StorageOp {
        StorageOp::UpsertMessage {
            id: id.into(),
            conversation: conv.into(),
            payload_json: payload.into(),
        }
    }

    fn update(id: &str, conv: &str, payload: &str) -> StorageOp {
        StorageOp::UpdateMessage {
            id: id.into(),
            conversation: conv.into(),
            payload_json: payload.into(),
        }
    }

    #[test]
    fn buffer_empty_and_should_flush() {
        let mut buf = StorageBuffer::new();
        assert!(buf.is_empty());
        assert_eq!(buf.pending_message_ops(), 0);
        assert!(!buf.should_flush(0));
        assert!(!buf.should_flush(DEFAULT_BUFFERED_FLUSH_THRESHOLD));

        buf.push(upsert("m1", "ch:0", "{}"));
        assert!(!buf.is_empty());
        assert_eq!(buf.pending_message_ops(), 1);
        assert!(!buf.should_flush(2));
        assert!(buf.should_flush(1));
    }

    #[test]
    fn buffer_coalesces_upserts_preserving_order_and_folds_updates_into_upserts() {
        let mut buf = StorageBuffer::new();
        buf.push(upsert("m1", "ch:0", r#"{"v":1}"#));
        buf.push(upsert("m2", "ch:0", r#"{"v":1}"#));
        buf.push(upsert("m1", "ch:0", r#"{"v":2}"#));
        buf.push(update("m2", "ch:0", r#"{"v":3}"#));
        buf.push(update("m3", "ch:0", r#"{"v":1}"#));
        buf.push(update("m3", "ch:0", r#"{"v":2}"#));

        assert_eq!(buf.pending_message_ops(), 3);
        let ops = buf.drain_ops();
        assert!(buf.is_empty());
        assert_eq!(
            ops,
            vec![
                upsert("m1", "ch:0", r#"{"v":2}"#),
                upsert("m2", "ch:0", r#"{"v":3}"#),
                update("m3", "ch:0", r#"{"v":2}"#),
            ]
        );
    }

    #[test]
    fn buffer_upsert_after_update_or_delete_supersedes_prior_state() {
        let mut buf = StorageBuffer::new();
        buf.push(update("m1", "ch:0", r#"{"v":1}"#));
        buf.push(upsert("m1", "ch:0", r#"{"v":2}"#));
        buf.push(StorageOp::DeleteMessages {
            ids: vec!["m2".into()],
        });
        buf.push(upsert("m2", "ch:0", r#"{"v":9}"#));

        let ops = buf.drain_ops();
        assert_eq!(
            ops,
            vec![
                upsert("m1", "ch:0", r#"{"v":2}"#),
                upsert("m2", "ch:0", r#"{"v":9}"#),
            ]
        );
    }

    #[test]
    fn buffer_delete_removes_from_upserts_and_updates_and_dedups_ids() {
        let mut buf = StorageBuffer::new();
        buf.push(upsert("m1", "ch:0", "{}"));
        buf.push(update("m2", "ch:0", "{}"));
        buf.push(upsert("m3", "ch:0", "{}"));
        buf.push(StorageOp::DeleteMessages {
            ids: vec!["m1".into(), "m2".into(), "m1".into()],
        });
        assert!(buf.should_flush(DEFAULT_BUFFERED_FLUSH_THRESHOLD));

        let ops = buf.drain_ops();
        assert_eq!(
            ops,
            vec![
                StorageOp::DeleteMessages {
                    ids: vec!["m1".into(), "m2".into()],
                },
                upsert("m3", "ch:0", "{}"),
            ]
        );
    }

    #[test]
    fn buffer_clear_conversation_drops_matching_messages_and_zeroes_unread() {
        let mut buf = StorageBuffer::new();
        buf.push(upsert("m1", "ch:0", "{}"));
        buf.push(update("m2", "ch:0", "{}"));
        buf.push(upsert("m3", "ch:1", "{}"));
        buf.push(StorageOp::SetUnread {
            conversation: "ch:0".into(),
            count: 5,
        });
        buf.push(StorageOp::ClearConversation {
            conversation: "ch:0".into(),
        });
        buf.push(StorageOp::ClearConversation {
            conversation: "ch:0".into(),
        });

        assert!(buf.should_flush(DEFAULT_BUFFERED_FLUSH_THRESHOLD));
        let ops = buf.drain_ops();
        assert_eq!(
            ops,
            vec![
                StorageOp::ClearConversation {
                    conversation: "ch:0".into(),
                },
                upsert("m3", "ch:1", "{}"),
                StorageOp::SetUnread {
                    conversation: "ch:0".into(),
                    count: 0,
                },
            ]
        );
    }

    #[test]
    fn buffer_extras_coalesce_put_and_delete() {
        let mut buf = StorageBuffer::new();
        buf.push(StorageOp::PutExtra {
            key: "links".into(),
            value_json: "[1]".into(),
        });
        buf.push(StorageOp::DeleteExtra {
            key: "links".into(),
        });
        buf.push(StorageOp::DeleteExtra { key: "old".into() });
        buf.push(StorageOp::PutExtra {
            key: "old".into(),
            value_json: "true".into(),
        });

        let ops = buf.drain_ops();
        assert_eq!(
            ops,
            vec![
                StorageOp::DeleteExtra {
                    key: "links".into(),
                },
                StorageOp::PutExtra {
                    key: "old".into(),
                    value_json: "true".into(),
                },
            ]
        );
    }

    #[test]
    fn buffer_replace_all_supersedes_prior_deltas_and_emits_in_safe_order() {
        let mut buf = StorageBuffer::new();
        buf.push(StorageOp::PutMeta {
            meta_json: r#"{"old":true}"#.into(),
        });
        buf.push(upsert("m1", "ch:0", "{}"));
        buf.push(StorageOp::DeleteMessages {
            ids: vec!["m0".into()],
        });
        buf.push(StorageOp::ClearConversation {
            conversation: "ch:1".into(),
        });
        buf.push(StorageOp::SetUnread {
            conversation: "ch:0".into(),
            count: 3,
        });
        buf.push(StorageOp::PutExtra {
            key: "links".into(),
            value_json: "[]".into(),
        });

        let mut unread = BTreeMap::new();
        unread.insert("ch:0".into(), 1);
        buf.push(StorageOp::ReplaceAll {
            meta_json: r#"{"fresh":true}"#.into(),
            messages: vec![StoredMessageBlob {
                id: "m9".into(),
                conversation: "ch:0".into(),
                payload_json: "{}".into(),
            }],
            unread: unread.clone(),
        });
        // Ops arriving after ReplaceAll are preserved and executed after it.
        buf.push(upsert("m10", "ch:0", "{}"));
        buf.push(StorageOp::PutMeta {
            meta_json: r#"{"after":true}"#.into(),
        });

        assert!(buf.should_flush(DEFAULT_BUFFERED_FLUSH_THRESHOLD));
        let ops = buf.drain_ops();
        assert_eq!(
            ops,
            vec![
                StorageOp::ReplaceAll {
                    meta_json: r#"{"fresh":true}"#.into(),
                    messages: vec![StoredMessageBlob {
                        id: "m9".into(),
                        conversation: "ch:0".into(),
                        payload_json: "{}".into(),
                    }],
                    unread,
                },
                upsert("m10", "ch:0", "{}"),
                StorageOp::PutMeta {
                    meta_json: r#"{"after":true}"#.into(),
                },
                StorageOp::PutExtra {
                    key: "links".into(),
                    value_json: "[]".into(),
                },
            ]
        );
    }

    #[test]
    fn buffer_forget_radio_clears_everything_and_emits_first() {
        let mut buf = StorageBuffer::new();
        buf.push(upsert("m1", "ch:0", "{}"));
        buf.push(StorageOp::PutMeta {
            meta_json: "{}".into(),
        });
        buf.push(StorageOp::PutExtra {
            key: "links".into(),
            value_json: "[]".into(),
        });
        buf.push(StorageOp::ForgetRadio {
            radio_key: "aa".repeat(32),
        });

        assert!(buf.should_flush(DEFAULT_BUFFERED_FLUSH_THRESHOLD));
        let ops = buf.drain_ops();
        assert_eq!(
            ops,
            vec![StorageOp::ForgetRadio {
                radio_key: "aa".repeat(32),
            }]
        );
    }

    #[test]
    fn buffer_drain_order_matches_atomic_contract() {
        let mut buf = StorageBuffer::new();
        buf.push(StorageOp::PutExtra {
            key: "k1".into(),
            value_json: "1".into(),
        });
        buf.push(StorageOp::DeleteExtra { key: "k2".into() });
        buf.push(StorageOp::PutMeta {
            meta_json: "{}".into(),
        });
        buf.push(StorageOp::SetUnread {
            conversation: "ch:2".into(),
            count: 4,
        });
        buf.push(update("u1", "ch:2", "{}"));
        buf.push(upsert("a1", "ch:2", "{}"));
        buf.push(StorageOp::DeleteMessages {
            ids: vec!["d1".into()],
        });
        buf.push(StorageOp::ClearConversation {
            conversation: "ch:0".into(),
        });

        let ops = buf.drain_ops();
        let tags: Vec<&str> = ops
            .iter()
            .map(|o| match o {
                StorageOp::ForgetRadio { .. } => "forget",
                StorageOp::ReplaceAll { .. } => "replace",
                StorageOp::ClearConversation { .. } => "clear",
                StorageOp::DeleteMessages { .. } => "delete",
                StorageOp::UpsertMessage { .. } => "upsert",
                StorageOp::UpdateMessage { .. } => "update",
                StorageOp::SetUnread { .. } => "unread",
                StorageOp::PutMeta { .. } => "meta",
                StorageOp::DeleteExtra { .. } => "del_extra",
                StorageOp::PutExtra { .. } => "put_extra",
            })
            .collect();
        assert_eq!(
            tags,
            vec![
                "clear",
                "delete",
                "upsert",
                "update",
                "unread",
                "unread",
                "meta",
                "del_extra",
                "put_extra"
            ]
        );
    }

    #[test]
    fn storage_op_serde_roundtrip() {
        let op = StorageOp::UpsertMessage {
            id: "m1".into(),
            conversation: "ch:0".into(),
            payload_json: r#"{"text":"hi"}"#.into(),
        };
        let json = serde_json::to_string(&op).unwrap();
        assert!(json.contains(r#""op":"upsertMessage""#));
        assert!(json.contains(r#""payloadJson""#));
        let back: StorageOp = serde_json::from_str(&json).unwrap();
        assert_eq!(back, op);
    }

    #[test]
    fn chunked_save_planner_matches_history_parts_semantics() {
        let msgs: Vec<String> = (0..450).map(|i| format!(r#"{{"id":"m{i}"}}"#)).collect();
        let hashes = compute_part_hashes(&msgs, HISTORY_PART_SIZE);
        assert_eq!(hashes.len(), 3);

        // First save with unknown layout writes everything and sets drop_all.
        let p0 = plan_chunked_save(None, r#"{"c":1}"#, None, &hashes);
        assert_eq!(
            p0,
            ChunkedSavePlan {
                head_changed: true,
                parts_count: 3,
                put_parts: vec![0, 1, 2],
                drop_all: true,
                drop_parts: vec![],
            }
        );

        // No-op save writes nothing.
        let p1 = plan_chunked_save(Some(r#"{"c":1}"#), r#"{"c":1}"#, Some(&hashes), &hashes);
        assert_eq!(
            p1,
            ChunkedSavePlan {
                head_changed: false,
                parts_count: 3,
                put_parts: vec![],
                drop_all: false,
                drop_parts: vec![],
            }
        );

        // Appending one message to the last part writes only part 2; head unchanged.
        let mut msgs2 = msgs.clone();
        msgs2.push(r#"{"id":"m450"}"#.into());
        let hashes2 = compute_part_hashes(&msgs2, HISTORY_PART_SIZE);
        assert_eq!(hashes2.len(), 3);
        let p2 = plan_chunked_save(Some(r#"{"c":1}"#), r#"{"c":1}"#, Some(&hashes), &hashes2);
        assert_eq!(
            p2,
            ChunkedSavePlan {
                head_changed: false,
                parts_count: 3,
                put_parts: vec![2],
                drop_all: false,
                drop_parts: vec![],
            }
        );

        // Shrinking drops trailing parts and marks head changed.
        let hashes3 = compute_part_hashes(&msgs[..100], HISTORY_PART_SIZE);
        assert_eq!(hashes3.len(), 1);
        let p3 = plan_chunked_save(Some(r#"{"c":1}"#), r#"{"c":1}"#, Some(&hashes2), &hashes3);
        assert_eq!(
            p3,
            ChunkedSavePlan {
                head_changed: true,
                parts_count: 1,
                put_parts: vec![0],
                drop_all: false,
                drop_parts: vec![1, 2],
            }
        );

        // Boundary separation in part hashes.
        let h_a = compute_part_hashes(&["ab".into(), "c".into()], 10);
        let h_b = compute_part_hashes(&["a".into(), "bc".into()], 10);
        assert_ne!(h_a, h_b);

        // Empty messages -> 0 parts.
        assert!(compute_part_hashes(&[], HISTORY_PART_SIZE).is_empty());

        // Assemble clamps to available parts.
        assert_eq!(assemble_part_indices(3, 5), 3);
        assert_eq!(assemble_part_indices(3, 2), 2);
        assert_eq!(assemble_part_indices(0, 4), 0);
    }

    #[test]
    fn fnv1a_hash_is_standard() {
        assert_eq!(hash_bytes_64(b""), 0xcbf2_9ce4_8422_2325);
        assert_eq!(hash_bytes_64(b"foobar"), 0x8594_4171_f739_67e8);
    }
}
