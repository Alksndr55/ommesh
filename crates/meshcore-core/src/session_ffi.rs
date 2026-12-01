//! UniFFI wrapper around [`meshcore_session::MeshSession`] with normalized SQLite persistence.
//!
//! Used by native mobile shells (Android Jetpack Compose, iOS SwiftUI) to drive
//! the companion protocol and persist contacts, channels, messages and unread
//! state in SQLite with strictly O(1) per-message incremental writes and typed
//! delta actions (no full-snapshot JSON serialization during message bursts).

use std::collections::BTreeMap;
use std::sync::{Arc, Mutex, MutexGuard};

use meshcore_domain::history::{
    dedup_message_key, plan_import, read_history_or_backup, write_history, ChannelInput,
    ContactInput, HistoryDirection, HistoryErrorKind, HistoryMessageStatus, HistorySelf,
    ImportTarget, MessageInput, PlanImportSource, WriteHistoryInput,
};
use meshcore_domain::routing::{NeighbourFilter, NeighbourSort, PingWay};
use meshcore_domain::storage::{
    StorageBuffer, StorageOp, StoredMessageBlob, DEFAULT_BUFFERED_FLUSH_THRESHOLD,
};
use meshcore_protocol::codes::{PUB_KEY_PREFIX_SIZE, TXT_TYPE_PLAIN};
use meshcore_session::{
    ChannelRecord, ContactRecord, MeshSession, MessageDirection, MessageRecord, MessageStatus,
    MetaSnapshot, PeerDataDeliveryRecord, PeerDataPacketRecord, PeerDataRouteStatus,
    PeerDataSendOptions, ReactionRecord, SessionEffect, SessionSnapshot,
};
use rusqlite::{params, Connection};

#[derive(Clone, Debug, PartialEq, uniffi::Record)]
pub struct FfiReaction {
    pub emoji: String,
    pub by: String,
    pub stamp: u32,
    pub mine: bool,
}

impl From<&ReactionRecord> for FfiReaction {
    fn from(r: &ReactionRecord) -> Self {
        Self {
            emoji: r.emoji.clone(),
            by: r.by.clone(),
            stamp: r.stamp,
            mine: r.mine,
        }
    }
}

#[derive(Clone, Debug, PartialEq, uniffi::Record)]
pub struct FfiMessage {
    pub id: String,
    pub conversation: String,
    pub is_out: bool,
    pub text: String,
    pub sender_name: Option<String>,
    pub timestamp: u32,
    pub received_at: i64,
    pub snr: Option<f64>,
    pub hops: Option<u32>,
    pub status: u8,
    pub ack_tag: Option<u32>,
    pub round_trip_ms: Option<u32>,
    pub error: Option<String>,
    pub reactions: Vec<FfiReaction>,
}

impl From<&MessageRecord> for FfiMessage {
    fn from(m: &MessageRecord) -> Self {
        Self {
            id: m.id.clone(),
            conversation: m.conversation.clone(),
            is_out: m.direction == MessageDirection::Out,
            text: m.text.clone(),
            sender_name: m.sender_name.clone(),
            timestamp: m.timestamp,
            received_at: m.received_at,
            snr: m.snr,
            hops: m.hops.map(|h| h as u32),
            status: status_to_u8(m.status),
            ack_tag: m.ack_tag,
            round_trip_ms: m.round_trip_ms,
            error: m.error.clone(),
            reactions: m.reactions.iter().map(FfiReaction::from).collect(),
        }
    }
}

fn status_to_u8(s: MessageStatus) -> u8 {
    match s {
        MessageStatus::Sending => 0,
        MessageStatus::Sent => 1,
        MessageStatus::Delivered => 2,
        MessageStatus::Failed => 3,
    }
}

fn u8_to_status(v: i64) -> MessageStatus {
    match v {
        0 => MessageStatus::Sending,
        1 => MessageStatus::Sent,
        3 => MessageStatus::Failed,
        _ => MessageStatus::Delivered,
    }
}

#[derive(Clone, Debug, PartialEq, uniffi::Record)]
pub struct FfiPeerDataPacket {
    pub sender_prefix: String,
    pub app_id: u16,
    pub payload: Vec<u8>,
    pub timestamp: u32,
    pub snr: f64,
    pub hops: Option<u32>,
}

impl From<&PeerDataPacketRecord> for FfiPeerDataPacket {
    fn from(p: &PeerDataPacketRecord) -> Self {
        Self {
            sender_prefix: p.sender_prefix.clone(),
            app_id: p.app_id,
            payload: p.payload.clone(),
            timestamp: p.timestamp,
            snr: p.snr,
            hops: p.hops.map(|h| h as u32),
        }
    }
}

#[derive(Clone, Debug, PartialEq, uniffi::Record)]
pub struct FfiPeerDataDelivery {
    pub packet_id: String,
    pub app_id: u16,
    pub peer_prefix: String,
    pub status: String,
    pub attempt: u8,
    pub flood: Option<bool>,
    pub est_timeout_ms: Option<u32>,
    pub rtt_ms: Option<u32>,
    pub retry_after_ms: Option<u32>,
    pub reason: Option<String>,
    pub error: Option<String>,
}

impl From<&PeerDataDeliveryRecord> for FfiPeerDataDelivery {
    fn from(u: &PeerDataDeliveryRecord) -> Self {
        Self {
            packet_id: u.packet_id.clone(),
            app_id: u.app_id,
            peer_prefix: u.peer_prefix.clone(),
            status: u.status.clone(),
            attempt: u.attempt,
            flood: u.flood,
            est_timeout_ms: u.est_timeout_ms,
            rtt_ms: u.rtt_ms,
            retry_after_ms: u.retry_after_ms,
            reason: u.reason.clone(),
            error: u.error.clone(),
        }
    }
}

#[derive(Clone, Debug, PartialEq, uniffi::Record)]
pub struct FfiPeerDataRouteStatus {
    pub contact_key: String,
    pub peer_prefix: String,
    pub mode: String,
    pub hops: Option<u32>,
    pub manual: bool,
    pub healthy: bool,
    pub flood_cooldown_remaining_ms: u64,
    pub queued_count: u32,
    pub airtime_wait_ms: u64,
    pub channel_busy: bool,
}

impl From<PeerDataRouteStatus> for FfiPeerDataRouteStatus {
    fn from(r: PeerDataRouteStatus) -> Self {
        Self {
            contact_key: r.contact_key,
            peer_prefix: r.peer_prefix,
            mode: r.mode,
            hops: r.hops.map(|h| h as u32),
            manual: r.manual,
            healthy: r.healthy,
            flood_cooldown_remaining_ms: r.flood_cooldown_remaining_ms,
            queued_count: r.queued_count,
            airtime_wait_ms: r.airtime_wait_ms,
            channel_busy: r.channel_busy,
        }
    }
}

#[derive(Clone, Debug, PartialEq, uniffi::Record)]
pub struct FfiSendPeerDataResult {
    pub packet_id: Option<String>,
    pub flood: bool,
    pub est_timeout_ms: u32,
    pub queued: bool,
    pub coalesced: bool,
    pub error: Option<String>,
    pub actions: Vec<SessionAction>,
}

#[derive(Clone, Debug, PartialEq, uniffi::Record)]
pub struct FfiRoutingStats {
    pub link_book_entries: u32,
    pub link_book_heap_bytes: u64,
    pub active_pings: u32,
    pub active_discoveries: u32,
    pub active_message_pings: u32,
    pub active_neighbour_fetches: u32,
}

#[derive(Clone, Debug, PartialEq, uniffi::Enum)]
pub enum SessionAction {
    SendFrame { write_id: u64, frame: Vec<u8> },
    SetTimer { timer_id: u64, millis: u64 },
    CancelTimer { timer_id: u64 },
    StateChanged,
    MetaChanged,
    RoutingChanged,
    MessageAdded { message: FfiMessage },
    MessageUpdated { message: FfiMessage },
    MessageDeleted { conversation: String, message_id: String },
    MessagesReloaded,
    ConversationCleared { conversation: String },
    UnreadChanged { conversation: String, count: u32 },
    PeerDataReceived { packet: FfiPeerDataPacket },
    PeerDataDelivery { update: FfiPeerDataDelivery },
    Log { line: String },
}

struct SessionInner {
    session: MeshSession,
    db: Option<Connection>,
    storage_buf: StorageBuffer,
    radio_key: String,
    pending_ts: i64,
    last_now_ms: i64,
}

impl Drop for SessionInner {
    fn drop(&mut self) {
        let ts = if self.last_now_ms > 0 {
            self.last_now_ms
        } else {
            now_epoch_ms()
        };
        if let Some((rk, json)) = self.session.routing_export_link_book(ts) {
            self.radio_key = rk.to_ascii_lowercase();
            self.storage_buf.push(StorageOp::PutExtra {
                key: "routing_links".to_string(),
                value_json: json,
            });
            if ts > 0 {
                self.pending_ts = ts;
            }
        }
        let _ = self.flush_pending_db();
    }
}

fn now_epoch_ms() -> i64 {
    std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map(|d| d.as_millis() as i64)
        .unwrap_or(0)
}

impl SessionInner {
    fn open(database: &str, app_name: &str) -> Self {
        let mut session = MeshSession::new(app_name);
        let mut radio_key = String::new();
        let db = match open_db(database) {
            Ok(mut conn) => {
                if let Ok(Some((meta, messages))) = load_normalized(&conn) {
                    let self_pk = meta.self_info.as_ref().map(|s| s.public_key.clone());
                    session.restore_parts(meta, messages);
                    if let Some(pk) = self_pk {
                        let rk = pk.to_ascii_lowercase();
                        radio_key = rk.clone();
                        if let Ok(Some(raw)) = load_link_book_from_db(&conn, &rk) {
                            session.routing_load_link_book(rk, &raw, 0);
                        }
                    }
                } else if let Ok(Some(json)) = load_legacy_snapshot(&conn) {
                    if let Ok(snapshot) = serde_json::from_str::<SessionSnapshot>(&json) {
                        let self_pk = snapshot.self_info.as_ref().map(|s| s.public_key.clone());
                        session.restore(snapshot);
                        let _ = migrate_to_normalized(&mut conn, &session);
                        if let Some(pk) = self_pk {
                            let rk = pk.to_ascii_lowercase();
                            radio_key = rk.clone();
                            if let Ok(Some(raw)) = load_link_book_from_db(&conn, &rk) {
                                session.routing_load_link_book(rk, &raw, 0);
                            }
                        }
                    }
                }
                Some(conn)
            }
            Err(_) => None,
        };
        Self {
            session,
            db,
            storage_buf: StorageBuffer::new(),
            radio_key,
            pending_ts: 0,
            last_now_ms: 0,
        }
    }

    fn emit_storage_op(&mut self, op: StorageOp) {
        self.storage_buf.push(op);
    }

    fn flush_pending_db(&mut self) -> Option<String> {
        if self.storage_buf.is_empty() {
            return None;
        }
        let ops = self.storage_buf.drain_ops();
        let ts = std::mem::take(&mut self.pending_ts);
        let Some(conn) = self.db.as_mut() else {
            return None;
        };
        let res = if ts > 0 {
            apply_storage_ops_at(conn, &self.radio_key, &ops, ts)
        } else {
            apply_storage_ops(conn, &self.radio_key, &ops)
        };
        if let Err(err) = res {
            return Some(format!("session db save failed: {err}"));
        }
        None
    }

    fn apply(&mut self, effects: Vec<SessionEffect>, now_ms: i64) -> Vec<SessionAction> {
        self.apply_with_mode(effects, now_ms, false)
    }

    fn apply_with_mode(
        &mut self,
        effects: Vec<SessionEffect>,
        now_ms: i64,
        buffered: bool,
    ) -> Vec<SessionAction> {
        self.apply_internal(effects, now_ms, buffered, false)
    }

    fn apply_replace_all(&mut self, effects: Vec<SessionEffect>, now_ms: i64) -> Vec<SessionAction> {
        let mut actions = self.apply_internal(effects, now_ms, true, true);
        let meta = self.session.meta_snapshot();
        if let Some(ref si) = meta.self_info {
            self.radio_key = si.public_key.to_ascii_lowercase();
        }
        let meta_json = serde_json::to_string(&meta).unwrap_or_else(|_| "{}".to_string());
        let mut messages = Vec::new();
        for list in self.session.messages_map().values() {
            for m in list {
                if let Ok(payload_json) = serde_json::to_string(m) {
                    messages.push(StoredMessageBlob {
                        id: m.id.clone(),
                        conversation: m.conversation.clone(),
                        payload_json,
                    });
                }
            }
        }
        self.emit_storage_op(StorageOp::ReplaceAll {
            meta_json,
            messages,
            unread: meta.unread,
        });
        if now_ms > 0 {
            self.pending_ts = now_ms;
        }
        if let Some(err_line) = self.flush_pending_db() {
            actions.push(SessionAction::Log { line: err_line });
        }
        actions.push(SessionAction::MetaChanged);
        actions.push(SessionAction::MessagesReloaded);
        actions
    }

    fn apply_internal(
        &mut self,
        effects: Vec<SessionEffect>,
        now_ms: i64,
        buffered: bool,
        defer_flush: bool,
    ) -> Vec<SessionAction> {
        if now_ms > 0 {
            self.last_now_ms = now_ms;
        }
        let mut actions = Vec::with_capacity(effects.len());
        let mut force_flush = !buffered;
        let mut need_meta = false;

        for effect in effects {
            match effect {
                SessionEffect::SendFrame { write_id, bytes } => {
                    actions.push(SessionAction::SendFrame {
                        write_id,
                        frame: bytes,
                    });
                }
                SessionEffect::SetTimer { timer_id, millis } => {
                    actions.push(SessionAction::SetTimer { timer_id, millis });
                }
                SessionEffect::CancelTimer { timer_id } => {
                    actions.push(SessionAction::CancelTimer { timer_id });
                }
                SessionEffect::StateChanged => {
                    actions.push(SessionAction::StateChanged);
                }
                SessionEffect::MetaChanged => {
                    actions.push(SessionAction::MetaChanged);
                }
                SessionEffect::PersistRequired => {
                    need_meta = true;
                    force_flush = true;
                }
                SessionEffect::MessageAdded { message } => {
                    actions.push(SessionAction::MessageAdded {
                        message: FfiMessage::from(&message),
                    });
                    if let Ok(payload_json) = serde_json::to_string(&message) {
                        self.emit_storage_op(StorageOp::UpsertMessage {
                            id: message.id,
                            conversation: message.conversation,
                            payload_json,
                        });
                    }
                }
                SessionEffect::MessageUpdated { message } => {
                    actions.push(SessionAction::MessageUpdated {
                        message: FfiMessage::from(&message),
                    });
                    if let Ok(payload_json) = serde_json::to_string(&message) {
                        self.emit_storage_op(StorageOp::UpdateMessage {
                            id: message.id,
                            conversation: message.conversation,
                            payload_json,
                        });
                    }
                }
                SessionEffect::MessageDeleted {
                    conversation,
                    message_id,
                } => {
                    actions.push(SessionAction::MessageDeleted {
                        conversation,
                        message_id: message_id.clone(),
                    });
                    self.emit_storage_op(StorageOp::DeleteMessages {
                        ids: vec![message_id],
                    });
                }
                SessionEffect::ConversationCleared { conversation } => {
                    actions.push(SessionAction::ConversationCleared {
                        conversation: conversation.clone(),
                    });
                    self.emit_storage_op(StorageOp::ClearConversation { conversation });
                }
                SessionEffect::UnreadChanged {
                    conversation,
                    count,
                } => {
                    actions.push(SessionAction::UnreadChanged {
                        conversation: conversation.clone(),
                        count,
                    });
                    self.emit_storage_op(StorageOp::SetUnread {
                        conversation,
                        count,
                    });
                }
                SessionEffect::PeerDataReceived { packet } => {
                    actions.push(SessionAction::PeerDataReceived {
                        packet: FfiPeerDataPacket::from(&packet),
                    });
                }
                SessionEffect::PeerDataDelivery { update } => {
                    actions.push(SessionAction::PeerDataDelivery {
                        update: FfiPeerDataDelivery::from(&update),
                    });
                }
                SessionEffect::RoutingChanged => {
                    actions.push(SessionAction::RoutingChanged);
                }
                SessionEffect::LinkBookLoadRequired { radio_key } => {
                    let ts = if now_ms > 0 { now_ms } else { now_epoch_ms() };
                    self.radio_key = radio_key.to_ascii_lowercase();
                    let loaded = self
                        .db
                        .as_ref()
                        .and_then(|conn| load_link_book_from_db(conn, &self.radio_key).ok())
                        .flatten()
                        .unwrap_or_else(|| "[]".to_string());
                    self.session.routing_load_link_book(radio_key, &loaded, ts);
                }
                SessionEffect::LinkBookPersist { radio_key } => {
                    let ts = if now_ms > 0 { now_ms } else { now_epoch_ms() };
                    self.radio_key = radio_key.to_ascii_lowercase();
                    if let Some((rk, json)) = self.session.routing_export_link_book(ts) {
                        self.radio_key = rk.to_ascii_lowercase();
                        self.emit_storage_op(StorageOp::PutExtra {
                            key: "routing_links".to_string(),
                            value_json: json,
                        });
                        force_flush = true;
                    }
                }
                SessionEffect::Log { line } => {
                    actions.push(SessionAction::Log { line });
                }
            }
        }

        if need_meta {
            let meta = self.session.meta_snapshot();
            if let Some(ref si) = meta.self_info {
                self.radio_key = si.public_key.to_ascii_lowercase();
            }
            if let Ok(meta_json) = serde_json::to_string(&meta) {
                self.emit_storage_op(StorageOp::PutMeta { meta_json });
            }
        }

        if !self.storage_buf.is_empty() {
            if now_ms > 0 {
                self.pending_ts = now_ms;
            }
            if !defer_flush
                && (force_flush || self.storage_buf.should_flush(DEFAULT_BUFFERED_FLUSH_THRESHOLD))
            {
                if let Some(err_line) = self.flush_pending_db() {
                    actions.push(SessionAction::Log { line: err_line });
                }
            }
        }

        actions
    }
}

fn open_db(path: &str) -> rusqlite::Result<Connection> {
    let conn = if path == ":memory:" || path.is_empty() {
        Connection::open_in_memory()?
    } else {
        Connection::open(path)?
    };
    conn.execute_batch(
        "PRAGMA journal_mode = WAL;
         PRAGMA synchronous = NORMAL;
         PRAGMA temp_store = MEMORY;
         PRAGMA cache_size = -16000;
         CREATE TABLE IF NOT EXISTS session_state (
             id INTEGER PRIMARY KEY CHECK (id = 1),
             snapshot_json TEXT NOT NULL,
             updated_at INTEGER NOT NULL
         );
         CREATE TABLE IF NOT EXISTS session_meta (
             id INTEGER PRIMARY KEY CHECK (id = 1),
             meta_json TEXT NOT NULL,
             updated_at INTEGER NOT NULL
         );
         CREATE TABLE IF NOT EXISTS messages (
             seq INTEGER PRIMARY KEY AUTOINCREMENT,
             id TEXT NOT NULL UNIQUE,
             conversation TEXT NOT NULL,
             direction INTEGER NOT NULL,
             text TEXT NOT NULL,
             sender_name TEXT,
             timestamp INTEGER NOT NULL,
             received_at INTEGER NOT NULL,
             snr REAL,
             hops INTEGER,
             status INTEGER NOT NULL,
             ack_tag INTEGER,
             round_trip_ms INTEGER,
             error TEXT,
             reactions_json TEXT,
             attempt INTEGER NOT NULL DEFAULT 0
         );
         CREATE INDEX IF NOT EXISTS idx_messages_conv_seq ON messages(conversation, seq);
         CREATE TABLE IF NOT EXISTS unread (
             conversation TEXT PRIMARY KEY,
             count INTEGER NOT NULL
         );
         CREATE TABLE IF NOT EXISTS routing_link_books (
             radio_key TEXT PRIMARY KEY,
             links_json TEXT NOT NULL,
             updated_at INTEGER NOT NULL
         );",
    )?;
    // Seamless additive upgrades for existing databases created before newer columns existed.
    let (has_reactions_col, has_attempt_col) = {
        let mut stmt = conn.prepare("PRAGMA table_info(messages)")?;
        let mut rows = stmt.query([])?;
        let mut has_reactions = false;
        let mut has_attempt = false;
        while let Some(row) = rows.next()? {
            let name: String = row.get(1)?;
            if name == "reactions_json" {
                has_reactions = true;
            } else if name == "attempt" {
                has_attempt = true;
            }
        }
        (has_reactions, has_attempt)
    };
    if !has_reactions_col {
        conn.execute("ALTER TABLE messages ADD COLUMN reactions_json TEXT", [])?;
    }
    if !has_attempt_col {
        conn.execute(
            "ALTER TABLE messages ADD COLUMN attempt INTEGER NOT NULL DEFAULT 0",
            [],
        )?;
    }
    Ok(conn)
}

fn load_link_book_from_db(conn: &Connection, radio_key: &str) -> rusqlite::Result<Option<String>> {
    let mut stmt =
        conn.prepare_cached("SELECT links_json FROM routing_link_books WHERE radio_key = ?1")?;
    let mut rows = stmt.query(params![radio_key])?;
    if let Some(row) = rows.next()? {
        Ok(Some(row.get(0)?))
    } else {
        Ok(None)
    }
}

fn load_legacy_snapshot(conn: &Connection) -> rusqlite::Result<Option<String>> {
    let mut stmt = conn.prepare("SELECT snapshot_json FROM session_state WHERE id = 1")?;
    let mut rows = stmt.query([])?;
    if let Some(row) = rows.next()? {
        Ok(Some(row.get(0)?))
    } else {
        Ok(None)
    }
}

fn load_normalized(
    conn: &Connection,
) -> rusqlite::Result<Option<(MetaSnapshot, BTreeMap<String, Vec<MessageRecord>>)>> {
    let meta_json: Option<String> = {
        let mut stmt = conn.prepare("SELECT meta_json FROM session_meta WHERE id = 1")?;
        let mut rows = stmt.query([])?;
        if let Some(row) = rows.next()? {
            Some(row.get(0)?)
        } else {
            None
        }
    };
    let Some(meta_json) = meta_json else {
        // Check if messages exist even without session_meta (e.g., fresh writes before meta)
        let msg_count: i64 = conn.query_row("SELECT COUNT(*) FROM messages", [], |r| r.get(0))?;
        if msg_count == 0 {
            return Ok(None);
        }
        let mut meta = MetaSnapshot::default();
        load_unread_into(conn, &mut meta.unread)?;
        let messages = load_all_messages(conn)?;
        return Ok(Some((meta, messages)));
    };
    let Ok(mut meta) = serde_json::from_str::<MetaSnapshot>(&meta_json) else {
        return Ok(None);
    };
    meta.unread.clear();
    load_unread_into(conn, &mut meta.unread)?;
    let messages = load_all_messages(conn)?;
    Ok(Some((meta, messages)))
}

fn load_unread_into(conn: &Connection, out: &mut BTreeMap<String, u32>) -> rusqlite::Result<()> {
    let mut stmt = conn.prepare("SELECT conversation, count FROM unread WHERE count > 0")?;
    let mut rows = stmt.query([])?;
    while let Some(row) = rows.next()? {
        let conv: String = row.get(0)?;
        let count: u32 = row.get(1)?;
        out.insert(conv, count);
    }
    Ok(())
}

fn encode_reactions_json(reactions: &[ReactionRecord]) -> Option<String> {
    if reactions.is_empty() {
        None
    } else {
        serde_json::to_string(reactions).ok()
    }
}

fn decode_reactions_json(raw: Option<String>) -> Vec<ReactionRecord> {
    raw.and_then(|s| serde_json::from_str::<Vec<ReactionRecord>>(&s).ok())
        .unwrap_or_default()
}

fn load_all_messages(conn: &Connection) -> rusqlite::Result<BTreeMap<String, Vec<MessageRecord>>> {
    let mut out: BTreeMap<String, Vec<MessageRecord>> = BTreeMap::new();
    let mut stmt = conn.prepare(
        "SELECT id, conversation, direction, text, sender_name, timestamp, received_at,
                snr, hops, status, ack_tag, round_trip_ms, error, reactions_json, attempt
         FROM messages
         ORDER BY seq ASC",
    )?;
    let mut rows = stmt.query([])?;
    while let Some(row) = rows.next()? {
        let conv: String = row.get(1)?;
        let dir_i: i64 = row.get(2)?;
        let hops_i: Option<i64> = row.get(8)?;
        let status_i: i64 = row.get(9)?;
        let ack_i: Option<i64> = row.get(10)?;
        let rtt_i: Option<i64> = row.get(11)?;
        let reactions_raw: Option<String> = row.get(13)?;
        let attempt_i: i64 = row.get(14)?;
        let rec = MessageRecord {
            id: row.get(0)?,
            conversation: conv.clone(),
            direction: if dir_i == 1 {
                MessageDirection::Out
            } else {
                MessageDirection::In
            },
            text: row.get(3)?,
            sender_name: row.get(4)?,
            timestamp: row.get::<_, i64>(5)?.max(0) as u32,
            received_at: row.get(6)?,
            snr: row.get(7)?,
            hops: hops_i.map(|v| v.max(0) as usize),
            status: u8_to_status(status_i),
            ack_tag: ack_i.map(|v| v.max(0) as u32),
            round_trip_ms: rtt_i.map(|v| v.max(0) as u32),
            error: row.get(12)?,
            reactions: decode_reactions_json(reactions_raw),
            attempt: attempt_i.clamp(0, u8::MAX as i64) as u8,
        };
        out.entry(conv).or_default().push(rec);
    }
    Ok(out)
}

fn migrate_to_normalized(conn: &mut Connection, session: &MeshSession) -> rusqlite::Result<()> {
    let meta = session.meta_snapshot();
    let radio_key = meta
        .self_info
        .as_ref()
        .map(|s| s.public_key.to_ascii_lowercase())
        .unwrap_or_default();
    let meta_json = serde_json::to_string(&meta).unwrap_or_else(|_| "{}".to_string());
    let mut messages = Vec::new();
    for list in session.messages_map().values() {
        for m in list {
            if let Ok(payload_json) = serde_json::to_string(m) {
                messages.push(StoredMessageBlob {
                    id: m.id.clone(),
                    conversation: m.conversation.clone(),
                    payload_json,
                });
            }
        }
    }
    let op = StorageOp::ReplaceAll {
        meta_json,
        messages,
        unread: meta.unread,
    };
    apply_storage_ops_at(conn, &radio_key, &[op], 0)?;
    conn.execute("DELETE FROM session_state", [])?;
    Ok(())
}

fn decode_message_payload(payload_json: &str) -> rusqlite::Result<MessageRecord> {
    serde_json::from_str::<MessageRecord>(payload_json)
        .map_err(|err| rusqlite::Error::ToSqlConversionFailure(Box::new(err)))
}

fn upsert_message_row(
    stmt: &mut rusqlite::CachedStatement<'_>,
    m: &MessageRecord,
) -> rusqlite::Result<()> {
    stmt.execute(params![
        m.id,
        m.conversation,
        if m.direction == MessageDirection::Out {
            1i64
        } else {
            0i64
        },
        m.text,
        m.sender_name,
        m.timestamp as i64,
        m.received_at,
        m.snr,
        m.hops.map(|h| h as i64),
        status_to_u8(m.status) as i64,
        m.ack_tag.map(|a| a as i64),
        m.round_trip_ms.map(|r| r as i64),
        m.error,
        encode_reactions_json(&m.reactions),
        m.attempt as i64,
    ])?;
    Ok(())
}

const SQL_UPSERT_MESSAGE: &str = "INSERT INTO messages
     (id, conversation, direction, text, sender_name, timestamp, received_at,
      snr, hops, status, ack_tag, round_trip_ms, error, reactions_json, attempt)
     VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12, ?13, ?14, ?15)
     ON CONFLICT(id) DO UPDATE SET
       conversation = excluded.conversation,
       direction = excluded.direction,
       text = excluded.text,
       sender_name = excluded.sender_name,
       timestamp = excluded.timestamp,
       received_at = excluded.received_at,
       snr = excluded.snr,
       hops = excluded.hops,
       status = excluded.status,
       ack_tag = excluded.ack_tag,
       round_trip_ms = excluded.round_trip_ms,
       error = excluded.error,
       reactions_json = excluded.reactions_json,
       attempt = excluded.attempt";

const SQL_UPDATE_MESSAGE: &str = "UPDATE messages
     SET timestamp = ?1,
         attempt = ?2,
         status = ?3,
         ack_tag = ?4,
         round_trip_ms = ?5,
         error = ?6,
         reactions_json = ?7
     WHERE id = ?8";

const SQL_UPSERT_META: &str = "INSERT INTO session_meta (id, meta_json, updated_at)
     VALUES (1, ?1, ?2)
     ON CONFLICT(id) DO UPDATE SET
       meta_json = excluded.meta_json,
       updated_at = excluded.updated_at";

const SQL_UPSERT_UNREAD: &str = "INSERT INTO unread (conversation, count) VALUES (?1, ?2)
     ON CONFLICT(conversation) DO UPDATE SET count = excluded.count";

fn extra_routing_links_key(key: &str, radio_key: &str) -> Option<String> {
    let rk = if key == "routing_links" {
        radio_key.to_ascii_lowercase()
    } else if let Some(rest) = key.strip_prefix("routing_links:") {
        rest.to_ascii_lowercase()
    } else {
        return None;
    };
    if rk.is_empty() {
        None
    } else {
        Some(rk)
    }
}

fn apply_storage_ops(
    conn: &mut Connection,
    radio_key: &str,
    ops: &[StorageOp],
) -> rusqlite::Result<()> {
    apply_storage_ops_at(conn, radio_key, ops, now_epoch_ms())
}

fn apply_storage_ops_at(
    conn: &mut Connection,
    radio_key: &str,
    ops: &[StorageOp],
    now_ms: i64,
) -> rusqlite::Result<()> {
    if ops.is_empty() {
        return Ok(());
    }
    let tx = conn.transaction()?;

    for op in ops {
        match op {
            StorageOp::PutMeta { meta_json } => {
                let mut ups_meta = tx.prepare_cached(SQL_UPSERT_META)?;
                ups_meta.execute(params![meta_json, now_ms])?;
            }
            StorageOp::UpsertMessage { payload_json, .. } => {
                let m = decode_message_payload(payload_json)?;
                let mut ins = tx.prepare_cached(SQL_UPSERT_MESSAGE)?;
                upsert_message_row(&mut ins, &m)?;
            }
            StorageOp::UpdateMessage { payload_json, .. } => {
                let m = decode_message_payload(payload_json)?;
                let mut upd = tx.prepare_cached(SQL_UPDATE_MESSAGE)?;
                upd.execute(params![
                    m.timestamp as i64,
                    m.attempt as i64,
                    status_to_u8(m.status) as i64,
                    m.ack_tag.map(|a| a as i64),
                    m.round_trip_ms.map(|r| r as i64),
                    m.error,
                    encode_reactions_json(&m.reactions),
                    m.id,
                ])?;
            }
            StorageOp::DeleteMessages { ids } => {
                let mut del_one = tx.prepare_cached("DELETE FROM messages WHERE id = ?1")?;
                for id in ids {
                    del_one.execute(params![id])?;
                }
            }
            StorageOp::ClearConversation { conversation } => {
                let mut del_m =
                    tx.prepare_cached("DELETE FROM messages WHERE conversation = ?1")?;
                del_m.execute(params![conversation])?;
                let mut del_u = tx.prepare_cached("DELETE FROM unread WHERE conversation = ?1")?;
                del_u.execute(params![conversation])?;
            }
            StorageOp::SetUnread {
                conversation,
                count,
            } => {
                if *count == 0 {
                    let mut del_u =
                        tx.prepare_cached("DELETE FROM unread WHERE conversation = ?1")?;
                    del_u.execute(params![conversation])?;
                } else {
                    let mut ups_u = tx.prepare_cached(SQL_UPSERT_UNREAD)?;
                    ups_u.execute(params![conversation, count])?;
                }
            }
            StorageOp::PutExtra { key, value_json } => {
                if let Some(rk) = extra_routing_links_key(key, radio_key) {
                    let mut ups = tx.prepare_cached(
                        "INSERT INTO routing_link_books (radio_key, links_json, updated_at)
                         VALUES (?1, ?2, ?3)
                         ON CONFLICT(radio_key) DO UPDATE SET
                           links_json = excluded.links_json,
                           updated_at = excluded.updated_at",
                    )?;
                    ups.execute(params![rk, value_json, now_ms])?;
                }
            }
            StorageOp::DeleteExtra { key } => {
                if let Some(rk) = extra_routing_links_key(key, radio_key) {
                    let mut del = tx.prepare_cached(
                        "DELETE FROM routing_link_books WHERE radio_key = ?1",
                    )?;
                    del.execute(params![rk])?;
                }
            }
            StorageOp::ReplaceAll {
                meta_json,
                messages,
                unread,
            } => {
                tx.execute("DELETE FROM messages", [])?;
                tx.execute("DELETE FROM unread", [])?;
                {
                    let mut ups_meta = tx.prepare_cached(SQL_UPSERT_META)?;
                    ups_meta.execute(params![meta_json, now_ms])?;
                }
                {
                    let mut ins = tx.prepare_cached(SQL_UPSERT_MESSAGE)?;
                    for blob in messages {
                        let m = decode_message_payload(&blob.payload_json)?;
                        upsert_message_row(&mut ins, &m)?;
                    }
                }
                {
                    let mut ups_u = tx.prepare_cached(SQL_UPSERT_UNREAD)?;
                    for (conv, &count) in unread {
                        if count > 0 {
                            ups_u.execute(params![conv, count])?;
                        }
                    }
                }
            }
            StorageOp::ForgetRadio {
                radio_key: target_rk,
            } => {
                let target_lower = target_rk.to_ascii_lowercase();
                if !target_lower.is_empty() {
                    let mut del_lb = tx.prepare_cached(
                        "DELETE FROM routing_link_books WHERE radio_key = ?1",
                    )?;
                    del_lb.execute(params![target_lower])?;
                }
                let stored_matches = {
                    let mut stmt =
                        tx.prepare_cached("SELECT meta_json FROM session_meta WHERE id = 1")?;
                    let mut rows = stmt.query([])?;
                    if let Some(row) = rows.next()? {
                        let raw: String = row.get(0)?;
                        serde_json::from_str::<MetaSnapshot>(&raw)
                            .ok()
                            .and_then(|m| m.self_info)
                            .is_some_and(|si| si.public_key.eq_ignore_ascii_case(&target_lower))
                    } else {
                        false
                    }
                };
                if target_lower.is_empty()
                    || radio_key.eq_ignore_ascii_case(&target_lower)
                    || stored_matches
                {
                    tx.execute("DELETE FROM messages", [])?;
                    tx.execute("DELETE FROM unread", [])?;
                    tx.execute("DELETE FROM session_meta", [])?;
                    tx.execute("DELETE FROM session_state", [])?;
                }
            }
        }
    }

    tx.commit()?;
    Ok(())
}

fn contact_record_to_input(c: &ContactRecord) -> ContactInput {
    let key = c.public_key.to_ascii_lowercase();
    let prefix: String = key.chars().take(PUB_KEY_PREFIX_SIZE * 2).collect();
    let (lat, lon) = if c.lat.is_finite()
        && (-90.0..=90.0).contains(&c.lat)
        && c.lon.is_finite()
        && (-180.0..=180.0).contains(&c.lon)
    {
        (c.lat, c.lon)
    } else {
        (0.0, 0.0)
    };
    ContactInput {
        key,
        prefix,
        kind: c.kind,
        flags: c.flags,
        out_path_len: c.out_path_len,
        out_path: c.out_path.to_ascii_lowercase(),
        name: c.name.clone(),
        last_advert: c.last_advert,
        lat,
        lon,
        last_mod: c.last_mod,
        last_heard_at: None,
        path_since: c.path_since,
        unsaved: false,
    }
}

#[derive(uniffi::Object)]
pub struct Session {
    inner: Mutex<SessionInner>,
}

#[uniffi::export]
impl Session {
    #[uniffi::constructor]
    pub fn new(database: String, app_name: String) -> Arc<Self> {
        Arc::new(Self {
            inner: Mutex::new(SessionInner::open(&database, &app_name)),
        })
    }

    pub fn connect(&self, now_ms: i64) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects = inner.session.connect(now_ms);
        inner.apply(effects, now_ms)
    }

    pub fn disconnect(&self, reason: Option<String>, now_ms: i64) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects = inner.session.disconnect(reason, now_ms);
        inner.apply(effects, now_ms)
    }

    pub fn from_radio(&self, frame: Vec<u8>, now_ms: i64) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects = inner.session.on_frame(&frame, now_ms);
        inner.apply(effects, now_ms)
    }

    /// Processes a radio frame while buffering message SQLite writes into batched transactions
    /// (auto-flushing every 256 rows, on metadata changes, or when `flush_db()` is called).
    pub fn from_radio_buffered(&self, frame: Vec<u8>, now_ms: i64) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects = inner.session.on_frame(&frame, now_ms);
        inner.apply_with_mode(effects, now_ms, true)
    }

    pub fn from_radio_batch(&self, frames: Vec<Vec<u8>>, now_ms: i64) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects = inner.session.on_frames_batch(&frames, now_ms);
        inner.apply(effects, now_ms)
    }

    /// Commits any buffered SQLite writes in a single WAL transaction.
    pub fn flush_db(&self) -> Vec<SessionAction> {
        let mut inner = self.lock();
        if let Some(line) = inner.flush_pending_db() {
            vec![SessionAction::Log { line }]
        } else {
            Vec::new()
        }
    }

    pub fn write_done(
        &self,
        write_id: u64,
        ok: bool,
        error: Option<String>,
        now_ms: i64,
    ) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects = inner.session.on_write_done(write_id, ok, error, now_ms);
        inner.apply_with_mode(effects, now_ms, true)
    }

    pub fn timeout(&self, timer_id: u64, now_ms: i64) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects = inner.session.on_timeout(timer_id, now_ms);
        inner.apply(effects, now_ms)
    }

    pub fn send_direct(
        &self,
        contact_pub_key_hex: String,
        text: String,
        now_ms: i64,
    ) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects = inner.session.send_direct(&contact_pub_key_hex, &text, now_ms);
        inner.apply(effects, now_ms)
    }

    pub fn send_channel(&self, channel_index: u8, text: String, now_ms: i64) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects = inner.session.send_channel(channel_index, &text, now_ms);
        inner.apply(effects, now_ms)
    }

    pub fn send_peer_data(
        &self,
        peer_prefix_hex: String,
        app_id: u16,
        payload: Vec<u8>,
        retry: bool,
        max_attempts: Option<u8>,
        replace_key: Option<String>,
        direct_only: bool,
        now_ms: i64,
    ) -> FfiSendPeerDataResult {
        let mut inner = self.lock();
        let options = PeerDataSendOptions {
            retry,
            max_attempts,
            replace_key,
            direct_only,
        };
        match inner.session.send_peer_data_with_options(
            &peer_prefix_hex,
            app_id,
            &payload,
            options,
            now_ms,
        ) {
            Ok((res, effects)) => {
                let actions = inner.apply(effects, now_ms);
                FfiSendPeerDataResult {
                    packet_id: Some(res.packet_id),
                    flood: res.flood,
                    est_timeout_ms: res.est_timeout_ms,
                    queued: res.queued,
                    coalesced: res.coalesced,
                    error: None,
                    actions,
                }
            }
            Err(error) => FfiSendPeerDataResult {
                packet_id: None,
                flood: false,
                est_timeout_ms: 0,
                queued: false,
                coalesced: false,
                error: Some(error),
                actions: Vec::new(),
            },
        }
    }

    pub fn cancel_peer_data(
        &self,
        peer_prefix_hex: String,
        app_id: u16,
        replace_key: Option<String>,
        now_ms: i64,
    ) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let (_removed, effects) = inner.session.cancel_peer_data(
            &peer_prefix_hex,
            app_id,
            replace_key.as_deref(),
        );
        inner.apply(effects, now_ms)
    }

    pub fn peer_data_route_status(
        &self,
        peer_prefix_hex: String,
        now_ms: i64,
    ) -> Option<FfiPeerDataRouteStatus> {
        let inner = self.lock();
        inner
            .session
            .peer_data_route_status(&peer_prefix_hex, now_ms)
            .map(FfiPeerDataRouteStatus::from)
    }

    pub fn focus(&self, conversation: Option<String>) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects = inner.session.focus(conversation);
        inner.apply(effects, 0)
    }

    pub fn send_advert(&self, flood: bool, now_ms: i64) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects = inner.session.send_advert(flood, now_ms);
        inner.apply(effects, now_ms)
    }

    pub fn refresh_battery(&self, now_ms: i64) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects = inner.session.refresh_battery(now_ms);
        inner.apply(effects, now_ms)
    }

    pub fn set_advert_name(&self, name: String, now_ms: i64) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects = inner.session.set_advert_name(&name, now_ms);
        inner.apply(effects, now_ms)
    }

    pub fn set_radio_params(
        &self,
        frequency_khz: u32,
        bandwidth_hz: u32,
        spreading_factor: u8,
        coding_rate: u8,
        now_ms: i64,
    ) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects = inner.session.set_radio_params(
            frequency_khz,
            bandwidth_hz,
            spreading_factor,
            coding_rate,
            now_ms,
        );
        inner.apply(effects, now_ms)
    }

    pub fn set_radio_params_ext(
        &self,
        frequency_khz: u32,
        bandwidth_hz: u32,
        spreading_factor: u8,
        coding_rate: u8,
        repeat: Option<bool>,
        now_ms: i64,
    ) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects = inner.session.set_radio_params_ext(
            frequency_khz,
            bandwidth_hz,
            spreading_factor,
            coding_rate,
            repeat,
            now_ms,
        );
        inner.apply(effects, now_ms)
    }

    pub fn request_own_stats(&self, now_ms: i64) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects = inner.session.request_own_stats(now_ms);
        inner.apply(effects, now_ms)
    }

    pub fn set_tx_power(&self, dbm: i8, now_ms: i64) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects = inner.session.set_tx_power(dbm, now_ms);
        inner.apply(effects, now_ms)
    }

    pub fn set_advert_lat_lon(&self, lat: f64, lon: f64, now_ms: i64) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects = inner.session.set_advert_lat_lon(lat, lon, now_ms);
        inner.apply(effects, now_ms)
    }

    pub fn reset_contact_path(&self, public_key_hex: String, now_ms: i64) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects = inner.session.reset_contact_path(&public_key_hex, now_ms);
        inner.apply(effects, now_ms)
    }

    pub fn set_contact_route(
        &self,
        public_key_hex: String,
        out_path_len: u8,
        out_path_hex: String,
        learned_at: Option<i64>,
        now_ms: i64,
    ) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects = inner.session.set_contact_route(
            &public_key_hex,
            out_path_len,
            &out_path_hex,
            learned_at,
            now_ms,
        );
        inner.apply(effects, now_ms)
    }

    pub fn set_flood_pinned(
        &self,
        public_key_hex: String,
        flood: bool,
        now_ms: i64,
    ) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects = inner
            .session
            .set_flood_pinned(&public_key_hex, flood, now_ms);
        inner.apply(effects, now_ms)
    }

    pub fn use_learned_routes(&self, public_key_hex: String, now_ms: i64) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects = inner.session.use_learned_routes(&public_key_hex, now_ms);
        inner.apply(effects, now_ms)
    }

    pub fn set_route_reset(
        &self,
        public_key_hex: String,
        minutes: Option<u32>,
        follow_default: bool,
        now_ms: i64,
    ) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects =
            inner
                .session
                .set_route_reset(&public_key_hex, minutes, follow_default, now_ms);
        inner.apply(effects, now_ms)
    }

    pub fn set_routing_defaults(
        &self,
        reset_after_min: Option<u32>,
        nodes_too: bool,
        now_ms: i64,
    ) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects = inner
            .session
            .set_routing_defaults(reset_after_min, nodes_too, now_ms);
        inner.apply(effects, now_ms)
    }

    pub fn sweep_stale_routes(&self, now_ms: i64) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects = inner.session.sweep_stale_routes(now_ms);
        inner.apply(effects, now_ms)
    }

    pub fn remove_contact(&self, public_key_hex: String, now_ms: i64) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects = inner.session.remove_contact(&public_key_hex, now_ms);
        inner.apply(effects, now_ms)
    }

    pub fn set_channel(
        &self,
        index: u8,
        name: String,
        secret_hex: Option<String>,
        now_ms: i64,
    ) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects = inner
            .session
            .set_channel(index, &name, secret_hex.as_deref(), now_ms);
        inner.apply(effects, now_ms)
    }

    pub fn reboot_radio(&self, now_ms: i64) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects = inner.session.reboot_radio(now_ms);
        inner.apply(effects, now_ms)
    }

    pub fn delete_conversation(&self, conversation: String) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects = inner.session.delete_conversation(&conversation);
        inner.apply(effects, 0)
    }

    pub fn send_login(
        &self,
        public_key_hex: String,
        password: String,
        now_ms: i64,
    ) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects = inner.session.send_login(&public_key_hex, &password, now_ms);
        inner.apply(effects, now_ms)
    }

    pub fn send_cli(
        &self,
        public_key_hex: String,
        command: String,
        now_ms: i64,
    ) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects = inner.session.send_cli(&public_key_hex, &command, now_ms);
        inner.apply(effects, now_ms)
    }

    pub fn run_own_cli(&self, command: String, now_ms: i64) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects = inner.session.run_own_cli(&command, now_ms);
        inner.apply(effects, now_ms)
    }

    pub fn clear_console(&self, public_key_hex: String) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects = inner.session.clear_console(&public_key_hex);
        inner.apply(effects, 0)
    }

    pub fn send_reaction(
        &self,
        conversation: String,
        message_id: String,
        emoji: String,
        now_ms: i64,
    ) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects = inner
            .session
            .send_reaction(&conversation, &message_id, &emoji, now_ms);
        inner.apply(effects, now_ms)
    }

    pub fn clear_unread_reactions(&self, conversation: String) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects = inner.session.clear_unread_reactions(&conversation);
        inner.apply(effects, 0)
    }

    pub fn delete_message(&self, conversation: String, message_id: String) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects = inner.session.delete_message(&conversation, &message_id);
        inner.apply(effects, 0)
    }

    pub fn retry_message(
        &self,
        conversation: String,
        message_id: String,
        flood: bool,
        now_ms: i64,
    ) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects = inner
            .session
            .retry_message(&conversation, &message_id, flood, now_ms);
        inner.apply(effects, now_ms)
    }

    pub fn add_contact_by_key(
        &self,
        public_key_hex: String,
        name: String,
        kind: u8,
        now_ms: i64,
    ) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects = inner
            .session
            .add_contact_by_key(&public_key_hex, &name, kind, now_ms);
        inner.apply(effects, now_ms)
    }

    pub fn add_heard_contact(
        &self,
        public_key_hex: String,
        kind: u8,
        now_ms: i64,
    ) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects = inner
            .session
            .add_heard_contact(&public_key_hex, kind, now_ms);
        inner.apply(effects, now_ms)
    }

    pub fn set_contact_favourite(
        &self,
        public_key_hex: String,
        favourite: bool,
        now_ms: i64,
    ) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects = inner
            .session
            .set_contact_favourite(&public_key_hex, favourite, now_ms);
        inner.apply(effects, now_ms)
    }

    pub fn rename_contact(
        &self,
        public_key_hex: String,
        name: String,
        now_ms: i64,
    ) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects = inner.session.rename_contact(&public_key_hex, &name, now_ms);
        inner.apply(effects, now_ms)
    }

    pub fn share_contact(&self, public_key_hex: String, now_ms: i64) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects = inner.session.share_contact(&public_key_hex, now_ms);
        inner.apply(effects, now_ms)
    }

    pub fn resync(&self, now_ms: i64) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects = inner.session.resync(now_ms);
        inner.apply(effects, now_ms)
    }

    pub fn set_path_hash_mode(&self, mode: u8, now_ms: i64) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects = inner.session.set_path_hash_mode(mode, now_ms);
        inner.apply(effects, now_ms)
    }

    pub fn set_default_flood_scope(
        &self,
        region: Option<String>,
        now_ms: i64,
    ) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects = inner
            .session
            .set_default_flood_scope(region.as_deref(), now_ms);
        inner.apply(effects, now_ms)
    }

    pub fn set_device_pin(&self, pin: u32, now_ms: i64) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects = inner.session.set_device_pin(pin, now_ms);
        inner.apply(effects, now_ms)
    }

    pub fn send_telemetry_req(
        &self,
        public_key_hex: Option<String>,
        now_ms: i64,
    ) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects = inner
            .session
            .send_telemetry_req(public_key_hex.as_deref(), now_ms);
        inner.apply(effects, now_ms)
    }

    pub fn send_status_req(&self, public_key_hex: String, now_ms: i64) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects = inner.session.send_status_req(&public_key_hex, now_ms);
        inner.apply(effects, now_ms)
    }

    pub fn send_neighbours_req(
        &self,
        public_key_hex: String,
        count: u8,
        offset: u16,
        now_ms: i64,
    ) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects = inner
            .session
            .send_neighbours_req(&public_key_hex, count, offset, now_ms);
        inner.apply(effects, now_ms)
    }

    pub fn send_trace_path(&self, path_bytes: Vec<u8>, flags: u8, now_ms: i64) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects = inner.session.send_trace_path(&path_bytes, flags, now_ms);
        inner.apply(effects, now_ms)
    }

    pub fn send_trace_path_tagged(
        &self,
        tag: u32,
        path_bytes: Vec<u8>,
        flags: u8,
        now_ms: i64,
    ) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects = inner
            .session
            .send_trace_path_tagged(tag, &path_bytes, flags, now_ms);
        inner.apply(effects, now_ms)
    }

    pub fn send_path_discovery(&self, public_key_hex: String, now_ms: i64) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects = inner.session.send_path_discovery(&public_key_hex, now_ms);
        inner.apply(effects, now_ms)
    }

    pub fn get_advert_path(&self, public_key_hex: String, now_ms: i64) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects = inner.session.get_advert_path(&public_key_hex, now_ms);
        inner.apply(effects, now_ms)
    }

    pub fn send_node_discover(&self, filter: u8, now_ms: i64) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects = inner.session.send_node_discover(filter, now_ms);
        inner.apply(effects, now_ms)
    }

    pub fn stop_node_discover(&self) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects = inner.session.stop_node_discover();
        inner.apply(effects, 0)
    }

    pub fn logout(&self, public_key_hex: String, now_ms: i64) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects = inner.session.logout(&public_key_hex, now_ms);
        inner.apply(effects, now_ms)
    }

    /// Exports the current radio's contacts, channels, and messages as an
    /// `ommesh-history` v1 JSON document (`docs/schema/history-v1.json`).
    /// Returns `None` if no radio identity (`self_info`) is present yet.
    pub fn export_history_json(&self, app_name: String, now_ms: i64) -> Option<String> {
        let inner = self.lock();
        let meta = inner.session.meta_snapshot();
        let self_info = meta.self_info.as_ref().map(|si| {
            let key = si.public_key.to_ascii_lowercase();
            let prefix: String = key.chars().take(PUB_KEY_PREFIX_SIZE * 2).collect();
            HistorySelf {
                key,
                name: si.name.clone(),
                prefix,
            }
        });
        let channels: Vec<ChannelInput> = meta
            .channels
            .iter()
            .filter(|ch| ch.secret.len() == 32)
            .map(|ch| ChannelInput {
                index: ch.index,
                name: ch.name.clone(),
                secret: ch.secret.to_ascii_lowercase(),
            })
            .collect();
        let contacts: Vec<ContactInput> =
            meta.contacts.iter().map(contact_record_to_input).collect();
        let mut all_msgs: Vec<&MessageRecord> = inner
            .session
            .messages_map()
            .values()
            .flat_map(|list| list.iter())
            .collect();
        all_msgs.sort_by_key(|m| (m.received_at, m.timestamp));
        let messages: Vec<MessageInput> = all_msgs
            .into_iter()
            .map(|m| MessageInput {
                id: m.id.clone(),
                conversation: m.conversation.clone(),
                direction: match m.direction {
                    MessageDirection::In => HistoryDirection::In,
                    MessageDirection::Out => HistoryDirection::Out,
                },
                text: m.text.clone(),
                sender: m.sender_name.clone(),
                sender_prefix: None,
                timestamp: m.timestamp,
                received_at: m.received_at,
                snr: m.snr,
                hops: m.hops.map(|h| h.min(63) as u8),
                txt_type: TXT_TYPE_PLAIN,
                status: if m.direction == MessageDirection::Out {
                    Some(match m.status {
                        MessageStatus::Sending => HistoryMessageStatus::Sending,
                        MessageStatus::Sent => HistoryMessageStatus::Sent,
                        MessageStatus::Delivered => HistoryMessageStatus::Delivered,
                        MessageStatus::Failed => HistoryMessageStatus::Failed,
                    })
                } else {
                    None
                },
                round_trip_ms: m.round_trip_ms.map(u64::from),
                error: m.error.clone(),
                echoes: Vec::new(),
                route: None,
            })
            .collect();

        let app = if app_name.trim().is_empty() {
            "Ommesh".to_string()
        } else {
            app_name
        };
        let ts = if now_ms > 0 { now_ms } else { now_epoch_ms() };
        let input = WriteHistoryInput {
            self_info,
            channels,
            contacts,
            removed: Vec::new(),
            messages,
            app,
            now_ms: ts,
        };
        let file = write_history(&input).ok()?;
        serde_json::to_string(&file).ok()
    }

    pub fn restore_backup_json(&self, snapshot_json: String) -> Vec<SessionAction> {
        match read_history_or_backup(&snapshot_json) {
            Ok(history_file) => {
                let mut inner = self.lock();
                let meta = inner.session.meta_snapshot();
                let now_ms = if inner.last_now_ms > 0 {
                    inner.last_now_ms
                } else {
                    now_epoch_ms()
                };
                let target_self = if let Some(ref si) = meta.self_info {
                    let key = si.public_key.to_ascii_lowercase();
                    let prefix: String = key.chars().take(PUB_KEY_PREFIX_SIZE * 2).collect();
                    HistorySelf {
                        key,
                        name: si.name.clone(),
                        prefix,
                    }
                } else {
                    let key = history_file.radio.key.to_ascii_lowercase();
                    let prefix: String = key.chars().take(PUB_KEY_PREFIX_SIZE * 2).collect();
                    HistorySelf {
                        key,
                        name: history_file.radio.name.clone().unwrap_or_default(),
                        prefix,
                    }
                };
                let synthesize_channels = meta.channels.is_empty();
                let target_channels: Vec<ChannelInput> = if synthesize_channels {
                    history_file
                        .channels
                        .iter()
                        .enumerate()
                        .filter_map(|(i, ch)| {
                            u8::try_from(i).ok().map(|index| ChannelInput {
                                index,
                                name: ch.name.clone(),
                                secret: ch.secret.to_ascii_lowercase(),
                            })
                        })
                        .collect()
                } else {
                    meta.channels
                        .iter()
                        .map(|ch| ChannelInput {
                            index: ch.index,
                            name: ch.name.clone(),
                            secret: ch.secret.to_ascii_lowercase(),
                        })
                        .collect()
                };
                let target_contacts: Vec<ContactInput> =
                    meta.contacts.iter().map(contact_record_to_input).collect();
                let target = ImportTarget {
                    self_info: target_self.clone(),
                    channels: target_channels.clone(),
                    contacts: target_contacts,
                    now_ms,
                };
                let source = PlanImportSource::from_history_file(history_file);
                let plan = match plan_import(&source, &target) {
                    Ok(p) => p,
                    Err(err) => {
                        return vec![SessionAction::Log {
                            line: err.to_string(),
                        }];
                    }
                };

                let mut existing_keys = std::collections::HashSet::new();
                let mut existing_ids = std::collections::HashSet::new();
                for list in inner.session.messages_map().values() {
                    for m in list {
                        existing_ids.insert(m.id.clone());
                        let dir = match m.direction {
                            MessageDirection::In => "in",
                            MessageDirection::Out => "out",
                        };
                        let sender_prefix: Option<String> = match m.direction {
                            MessageDirection::Out => Some(target_self.prefix.clone()),
                            MessageDirection::In => {
                                if let Some(rest) = m.conversation.strip_prefix("c:") {
                                    Some(rest.chars().take(PUB_KEY_PREFIX_SIZE * 2).collect())
                                } else if let Some(rest) = m.conversation.strip_prefix("p:") {
                                    Some(rest.to_string())
                                } else {
                                    None
                                }
                            }
                        };
                        existing_keys.insert(dedup_message_key(
                            &m.conversation,
                            dir,
                            m.timestamp,
                            m.sender_name.as_deref(),
                            sender_prefix.as_deref(),
                            &m.text,
                        ));
                    }
                }

                let mut snap = SessionSnapshot::default();
                snap.contacts = plan
                    .history
                    .contacts
                    .into_iter()
                    .map(|c| ContactRecord {
                        public_key: c.key,
                        kind: c.kind,
                        flags: c.flags,
                        out_path_len: c.out_path_len,
                        out_path: c.out_path,
                        name: c.name,
                        last_advert: c.last_advert,
                        lat: c.lat,
                        lon: c.lon,
                        last_mod: c.last_mod,
                        path_since: c.path_since,
                    })
                    .collect();
                if synthesize_channels {
                    snap.channels = target_channels
                        .into_iter()
                        .map(|ch| ChannelRecord {
                            index: ch.index,
                            name: ch.name,
                            secret: ch.secret,
                        })
                        .collect();
                }
                let mut id_seq: u64 = 0;
                for m in plan.history.messages {
                    let key = dedup_message_key(
                        &m.conversation,
                        m.direction.as_str(),
                        m.timestamp,
                        m.sender.as_deref(),
                        m.sender_prefix.as_deref(),
                        &m.text,
                    );
                    if !existing_keys.insert(key) {
                        continue;
                    }
                    let id = if m.id.is_empty() || existing_ids.contains(&m.id) {
                        loop {
                            let candidate = format!("imp-{now_ms}-{id_seq}");
                            id_seq += 1;
                            if existing_ids.insert(candidate.clone()) {
                                break candidate;
                            }
                        }
                    } else {
                        existing_ids.insert(m.id.clone());
                        m.id
                    };
                    let rec = MessageRecord {
                        id,
                        conversation: m.conversation.clone(),
                        direction: match m.direction {
                            HistoryDirection::In => MessageDirection::In,
                            HistoryDirection::Out => MessageDirection::Out,
                        },
                        text: m.text,
                        sender_name: m.sender,
                        timestamp: m.timestamp,
                        received_at: m.received_at,
                        snr: m.snr,
                        hops: m.hops.map(usize::from),
                        status: match m.status {
                            Some(HistoryMessageStatus::Queued)
                            | Some(HistoryMessageStatus::Failed) => MessageStatus::Failed,
                            Some(HistoryMessageStatus::Sending) => MessageStatus::Sending,
                            Some(HistoryMessageStatus::Sent)
                            | Some(HistoryMessageStatus::Unconfirmed)
                            | Some(HistoryMessageStatus::Unheard) => MessageStatus::Sent,
                            Some(HistoryMessageStatus::Delivered) | None => {
                                MessageStatus::Delivered
                            }
                        },
                        ack_tag: None,
                        round_trip_ms: m.round_trip_ms.map(|v| v.min(u32::MAX as u64) as u32),
                        error: m.error,
                        reactions: Vec::new(),
                        attempt: m.attempt.min(u8::MAX as u32) as u8,
                    };
                    snap.messages.entry(m.conversation).or_default().push(rec);
                }

                let effects = inner.session.restore_backup(snap);
                inner.apply_replace_all(effects, now_ms)
            }
            Err(err) if err.kind != HistoryErrorKind::NotHistory => {
                vec![SessionAction::Log { line: err.message }]
            }
            Err(_) => {
                let Ok(snap) = serde_json::from_str::<SessionSnapshot>(&snapshot_json) else {
                    return Vec::new();
                };
                let mut inner = self.lock();
                let effects = inner.session.restore_backup(snap);
                inner.apply_replace_all(effects, 0)
            }
        }
    }

    pub fn meta_snapshot_json(&self) -> String {
        let inner = self.lock();
        serde_json::to_string(&inner.session.meta_snapshot()).unwrap_or_else(|_| "{}".to_string())
    }

    // ---- Rust-backed Routing Engine & Overlay UniFFI API ----

    pub fn routing_snapshot_json(&self) -> String {
        let inner = self.lock();
        serde_json::to_string(inner.session.routing_snapshot()).unwrap_or_else(|_| "{}".to_string())
    }

    pub fn routing_overlay_json(
        &self,
        selected_profile_key: Option<String>,
        now_ms: i64,
        ru: bool,
    ) -> String {
        let inner = self.lock();
        let ov = inner
            .session
            .routing_overlay(selected_profile_key.as_deref(), now_ms, ru);
        serde_json::to_string(&ov).unwrap_or_else(|_| "{}".to_string())
    }

    pub fn routing_relay_choices_json(
        &self,
        prev: String,
        target: String,
        taken: Vec<String>,
        query: String,
        size_bytes: u32,
        now_ms: i64,
    ) -> String {
        let inner = self.lock();
        let choices = inner.session.routing_relay_choices(
            &prev,
            &target,
            &taken,
            &query,
            size_bytes as usize,
            now_ms,
        );
        serde_json::to_string(&choices).unwrap_or_else(|_| "{}".to_string())
    }

    pub fn routing_neighbour_rows_json(
        &self,
        hub_key: String,
        now_ms: i64,
        order: String,
    ) -> String {
        let sort = match order.to_ascii_uppercase().as_str() {
            "HEARD" => NeighbourSort::Heard,
            _ => NeighbourSort::Signal,
        };
        let inner = self.lock();
        let rows = inner.session.routing_neighbour_rows(&hub_key, now_ms, sort);
        serde_json::to_string(&rows).unwrap_or_else(|_| "[]".to_string())
    }

    pub fn routing_stats(&self) -> FfiRoutingStats {
        let inner = self.lock();
        let st = inner.session.routing_stats();
        FfiRoutingStats {
            link_book_entries: st.link_book_entries as u32,
            link_book_heap_bytes: st.link_book_heap_bytes as u64,
            active_pings: st.active_pings as u32,
            active_discoveries: st.active_discoveries as u32,
            active_message_pings: st.active_message_pings as u32,
            active_neighbour_fetches: st.active_neighbour_fetches as u32,
        }
    }

    pub fn routing_open_route(
        &self,
        key: String,
        draft: Option<Vec<String>>,
        now_ms: i64,
    ) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects = inner.session.routing_open_route(&key, draft, now_ms);
        inner.apply(effects, now_ms)
    }

    pub fn routing_edit_route(
        &self,
        key: String,
        draft: Vec<String>,
        now_ms: i64,
    ) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects = inner.session.routing_edit_route(&key, draft, now_ms);
        inner.apply(effects, now_ms)
    }

    pub fn routing_cancel_route_edit(&self, now_ms: i64) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects = inner.session.routing_cancel_route_edit(now_ms);
        inner.apply(effects, now_ms)
    }

    pub fn routing_open_span(
        &self,
        from: String,
        to: Option<String>,
        now_ms: i64,
    ) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects = inner.session.routing_open_span(&from, to, now_ms);
        inner.apply(effects, now_ms)
    }

    pub fn routing_open_neighbours(
        &self,
        key: String,
        link: Option<String>,
        now_ms: i64,
    ) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects = inner.session.routing_open_neighbours(&key, link, now_ms);
        inner.apply(effects, now_ms)
    }

    pub fn routing_set_neighbour_link(
        &self,
        link: Option<String>,
        now_ms: i64,
    ) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects = inner.session.routing_set_neighbour_link(link, now_ms);
        inner.apply(effects, now_ms)
    }

    pub fn routing_set_neighbour_filter_json(
        &self,
        filter_json: String,
        now_ms: i64,
    ) -> Vec<SessionAction> {
        let filter: NeighbourFilter = serde_json::from_str(&filter_json).unwrap_or_default();
        let mut inner = self.lock();
        let effects = inner.session.routing_set_neighbour_filter(filter, now_ms);
        inner.apply(effects, now_ms)
    }

    pub fn routing_set_neighbour_sort(&self, order: String, now_ms: i64) -> Vec<SessionAction> {
        let sort = match order.to_ascii_uppercase().as_str() {
            "HEARD" => NeighbourSort::Heard,
            _ => NeighbourSort::Signal,
        };
        let mut inner = self.lock();
        let effects = inner.session.routing_set_neighbour_sort(sort, now_ms);
        inner.apply(effects, now_ms)
    }

    pub fn routing_close_tool(&self, now_ms: i64) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects = inner.session.routing_close_tool(now_ms);
        inner.apply(effects, now_ms)
    }

    pub fn routing_close_all_tools(&self, now_ms: i64) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects = inner.session.routing_close_all_tools(now_ms);
        inner.apply(effects, now_ms)
    }

    pub fn routing_set_route(
        &self,
        key: String,
        hashes: Vec<String>,
        learned_at: Option<i64>,
        now_ms: i64,
    ) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let (_, effects) = inner
            .session
            .routing_set_route(&key, &hashes, learned_at, now_ms);
        inner.apply(effects, now_ms)
    }

    pub fn routing_forget_route(&self, key: String, now_ms: i64) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects = inner.session.routing_forget_route(&key, now_ms);
        inner.apply(effects, now_ms)
    }

    pub fn routing_set_way(&self, key: String, way: String, now_ms: i64) -> Vec<SessionAction> {
        let parsed = match way.to_ascii_uppercase().as_str() {
            "DIRECT" => PingWay::Direct,
            "FLOOD" => PingWay::Flood,
            "MESSAGE" => PingWay::Message,
            _ => PingWay::Route,
        };
        let mut inner = self.lock();
        let effects = inner.session.routing_set_way(&key, parsed, now_ms);
        inner.apply(effects, now_ms)
    }

    pub fn routing_forget_way(&self, key: String, now_ms: i64) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects = inner.session.routing_forget_way(&key, now_ms);
        inner.apply(effects, now_ms)
    }

    pub fn routing_stop_ping(&self, key: String, now_ms: i64) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects = inner.session.routing_stop_ping(&key, now_ms);
        inner.apply(effects, now_ms)
    }

    pub fn routing_clear_ping(&self, key: String, now_ms: i64) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects = inner.session.routing_clear_ping(&key, now_ms);
        inner.apply(effects, now_ms)
    }

    pub fn routing_settle_ping(
        &self,
        key: String,
        relays: Vec<String>,
        now_ms: i64,
    ) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects = inner.session.routing_settle_ping(&key, &relays, now_ms);
        inner.apply(effects, now_ms)
    }

    pub fn routing_settle_direct(&self, key: String, now_ms: i64) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects = inner.session.routing_settle_direct(&key, now_ms);
        inner.apply(effects, now_ms)
    }

    pub fn routing_ping_once(
        &self,
        key: String,
        direct: bool,
        now_ms: i64,
    ) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects = inner.session.routing_ping_once(&key, direct, now_ms);
        inner.apply(effects, now_ms)
    }

    pub fn routing_ping(
        &self,
        key: String,
        via: Option<Vec<String>>,
        now_ms: i64,
    ) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects = inner.session.routing_ping(&key, via, now_ms);
        inner.apply(effects, now_ms)
    }

    pub fn routing_find_way_round(&self, key: String, now_ms: i64) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects = inner.session.routing_find_way_round(&key, now_ms);
        inner.apply(effects, now_ms)
    }

    pub fn routing_keep_looking(&self, key: String, now_ms: i64) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects = inner.session.routing_keep_looking(&key, now_ms);
        inner.apply(effects, now_ms)
    }

    pub fn routing_undo_found(&self, key: String, now_ms: i64) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects = inner.session.routing_undo_found(&key, now_ms);
        inner.apply(effects, now_ms)
    }

    pub fn routing_discover(&self, key: String, now_ms: i64) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects = inner.session.routing_discover(&key, now_ms);
        inner.apply(effects, now_ms)
    }

    pub fn routing_undo_discovery(&self, key: String, now_ms: i64) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects = inner.session.routing_undo_discovery(&key, now_ms);
        inner.apply(effects, now_ms)
    }

    pub fn routing_forget_discovery(&self, key: String, now_ms: i64) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects = inner.session.routing_forget_discovery(&key, now_ms);
        inner.apply(effects, now_ms)
    }

    pub fn routing_ping_by_message(&self, key: String, now_ms: i64) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects = inner.session.routing_ping_by_message(&key, now_ms);
        inner.apply(effects, now_ms)
    }

    pub fn routing_fetch_all_neighbours(
        &self,
        key: String,
        force: bool,
        now_ms: i64,
    ) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects = inner
            .session
            .routing_fetch_all_neighbours(&key, force, now_ms);
        inner.apply(effects, now_ms)
    }

    pub fn all_messages_page(&self, offset: u32, limit: u32) -> Vec<FfiMessage> {
        let inner = self.lock();
        let off = offset as usize;
        let lim = limit as usize;
        let mut out = Vec::with_capacity(lim.min(4096));
        let mut seen = 0usize;
        for list in inner.session.messages_map().values() {
            if seen + list.len() <= off {
                seen += list.len();
                continue;
            }
            let start = off.saturating_sub(seen);
            for m in list.iter().skip(start) {
                if out.len() >= lim {
                    return out;
                }
                out.push(FfiMessage::from(m));
            }
            seen += list.len();
            if out.len() >= lim {
                break;
            }
        }
        out
    }

    pub fn total_message_count(&self) -> u32 {
        let inner = self.lock();
        inner
            .session
            .messages_map()
            .values()
            .map(|v| v.len() as u32)
            .sum()
    }

    pub fn snapshot_json(&self) -> String {
        let inner = self.lock();
        serde_json::to_string(&inner.session.snapshot()).unwrap_or_else(|_| "{}".to_string())
    }
}

impl Session {
    fn lock(&self) -> MutexGuard<'_, SessionInner> {
        self.inner.lock().unwrap_or_else(|p| p.into_inner())
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use meshcore_protocol::bytes::ByteWriter;
    use meshcore_protocol::codes::*;
    use std::time::Instant;

    fn ack_first_write(s: &Session, actions: &[SessionAction], now: i64) {
        if let Some(write_id) = actions.iter().find_map(|a| match a {
            SessionAction::SendFrame { write_id, .. } => Some(*write_id),
            _ => None,
        }) {
            s.write_done(write_id, true, None, now);
        }
    }

    fn build_self_info(name: &str) -> Vec<u8> {
        let mut w = ByteWriter::new();
        w.u8(RESP_SELF_INFO)
            .u8(ADV_TYPE_CHAT)
            .i8(20)
            .i8(22)
            .bytes(&[0x22u8; 32])
            .i32(55_000_000)
            .i32(73_000_000)
            .u8(0)
            .u8(0)
            .u8(0)
            .u8(0)
            .u32(869_525)
            .u32(250_000)
            .u8(11)
            .u8(5)
            .string(name);
        w.into_bytes()
    }

    fn build_channel_msg(ch: u8, ts: u32, text: &str) -> Vec<u8> {
        let mut w = ByteWriter::new();
        w.u8(RESP_CHANNEL_MSG_RECV_V3)
            .i8(24)
            .u8(0)
            .u8(0)
            .u8(ch)
            .u8(1)
            .u8(TXT_TYPE_PLAIN)
            .u32(ts)
            .string(text);
        w.into_bytes()
    }

    #[test]
    fn session_persists_snapshot_to_sqlite_across_restarts() {
        let path = crate::store::scratch("session-sqlite");
        let now = 1_730_000_500_000;

        {
            let s = Session::new(path.clone(), "Ommesh".into());
            let actions = s.connect(now);
            ack_first_write(&s, &actions, now);
            s.from_radio(build_self_info("PersistedNode"), now + 10);
            s.send_channel(0, "hello normalized sqlite".into(), now + 20);
        }

        // Reopen from disk
        let s2 = Session::new(path, "Ommesh".into());
        let meta: MetaSnapshot = serde_json::from_str(&s2.meta_snapshot_json()).unwrap();
        assert_eq!(meta.self_info.as_ref().unwrap().name, "PersistedNode");
        assert_eq!(s2.total_message_count(), 1);
        let msgs = s2.all_messages_page(0, 10);
        assert_eq!(msgs.len(), 1);
        assert_eq!(msgs[0].text, "hello normalized sqlite");
    }

    #[test]
    fn reactions_persist_in_sqlite_and_surface_in_ffi_message() {
        let path = crate::store::scratch("session-sqlite-reactions");
        let now = 1_730_000_500_000i64;

        let msg_id = {
            let s = Session::new(path.clone(), "Ommesh".into());
            let actions = s.connect(now);
            ack_first_write(&s, &actions, now);
            let actions = s.from_radio(build_self_info("ReactNode"), now + 1);
            ack_first_write(&s, &actions, now + 2);

            let mut dev = ByteWriter::new();
            dev.u8(RESP_DEVICE_INFO)
                .u8(14)
                .u8(100)
                .u8(1)
                .u32(0)
                .bytes(&[0u8; 12])
                .bytes(&[0u8; 40])
                .bytes(&[0u8; 20]);
            let actions = s.from_radio(dev.into_bytes(), now + 3);
            ack_first_write(&s, &actions, now + 4);
            let actions = s.from_radio(vec![RESP_OK], now + 5);
            ack_first_write(&s, &actions, now + 6);
            let mut cs = ByteWriter::new();
            cs.u8(RESP_CONTACTS_START).u32(0);
            s.from_radio(cs.into_bytes(), now + 7);
            let mut ce = ByteWriter::new();
            ce.u8(RESP_END_OF_CONTACTS).u32(0);
            let actions = s.from_radio(ce.into_bytes(), now + 8);
            ack_first_write(&s, &actions, now + 9);
            let mut batt = ByteWriter::new();
            batt.u8(RESP_BATT_AND_STORAGE).u16(4000).u32(10).u32(512);
            let actions = s.from_radio(batt.into_bytes(), now + 10);
            ack_first_write(&s, &actions, now + 11);
            let actions = s.from_radio(vec![RESP_DEFAULT_FLOOD_SCOPE, 0], now + 11);
            ack_first_write(&s, &actions, now + 11);
            let mut ch0 = ByteWriter::new();
            ch0.u8(RESP_CHANNEL_INFO)
                .u8(0)
                .bytes(&[b'P'; 32])
                .bytes(&[1u8; 16]);
            let actions = s.from_radio(ch0.into_bytes(), now + 12);
            ack_first_write(&s, &actions, now + 13);
            s.from_radio(vec![RESP_NO_MORE_MESSAGES], now + 14);

            let actions = s.send_channel(0, "react to me".into(), now + 20);
            ack_first_write(&s, &actions, now + 20);
            s.from_radio(vec![RESP_OK], now + 21);

            let msgs = s.all_messages_page(0, 10);
            let id = msgs[0].id.clone();

            let actions = s.send_reaction("ch:0".into(), id.clone(), "🔥".into(), now + 30);
            assert!(
                actions
                    .iter()
                    .any(|a| matches!(a, SessionAction::SendFrame { frame, .. } if frame[0] == CMD_SEND_CHANNEL_DATA)),
                "must transmit CMD_SEND_CHANNEL_DATA frame"
            );
            let updated = actions.iter().find_map(|a| match a {
                SessionAction::MessageUpdated { message } => Some(message.clone()),
                _ => None,
            });
            let updated = updated.expect("must emit MessageUpdated with reaction");
            assert_eq!(updated.reactions.len(), 1);
            assert_eq!(updated.reactions[0].emoji, "🔥");
            assert!(updated.reactions[0].mine);
            ack_first_write(&s, &actions, now + 30);
            s.from_radio(vec![RESP_OK], now + 31);
            id
        };

        // Reopen from SQLite and verify reactions survived restart
        let s2 = Session::new(path, "Ommesh".into());
        let msgs = s2.all_messages_page(0, 10);
        assert_eq!(msgs.len(), 1);
        assert_eq!(msgs[0].id, msg_id);
        assert_eq!(msgs[0].reactions.len(), 1);
        assert_eq!(msgs[0].reactions[0].emoji, "🔥");
        assert_eq!(msgs[0].reactions[0].by, "ReactNode");
        assert!(msgs[0].reactions[0].mine);
    }

    #[test]
    fn burst_50k_messages_is_linear_not_quadratic() {
        let path = crate::store::scratch("session-burst-50k");
        let now = 1_730_000_500_000i64;
        let s = Session::new(path.clone(), "Ommesh".into());
        let actions = s.connect(now);
        ack_first_write(&s, &actions, now);
        let actions = s.from_radio(build_self_info("BurstNode"), now + 1);
        ack_first_write(&s, &actions, now + 2);

        // Complete minimal handshake: DeviceInfo(1 ch), SetTime OK, Contacts empty, Batt, Channel 0
        let mut dev = ByteWriter::new();
        dev.u8(RESP_DEVICE_INFO)
            .u8(14)
            .u8(100)
            .u8(1)
            .u32(0)
            .bytes(&[0u8; 12])
            .bytes(&[0u8; 40])
            .bytes(&[0u8; 20]);
        let actions = s.from_radio(dev.into_bytes(), now + 3);
        ack_first_write(&s, &actions, now + 4);
        let actions = s.from_radio(vec![RESP_OK], now + 5); // SetTime
        ack_first_write(&s, &actions, now + 6);
        let mut cs = ByteWriter::new();
        cs.u8(RESP_CONTACTS_START).u32(0);
        s.from_radio(cs.into_bytes(), now + 7);
        let mut ce = ByteWriter::new();
        ce.u8(RESP_END_OF_CONTACTS).u32(0);
        let actions = s.from_radio(ce.into_bytes(), now + 8);
        ack_first_write(&s, &actions, now + 9);
        let mut batt = ByteWriter::new();
        batt.u8(RESP_BATT_AND_STORAGE).u16(4000).u32(10).u32(512);
        let actions = s.from_radio(batt.into_bytes(), now + 10);
        ack_first_write(&s, &actions, now + 11);
        let actions = s.from_radio(vec![RESP_DEFAULT_FLOOD_SCOPE, 0], now + 11);
        ack_first_write(&s, &actions, now + 11);
        let mut ch0 = ByteWriter::new();
        ch0.u8(RESP_CHANNEL_INFO).u8(0).bytes(&[b'P'; 32]).bytes(&[1u8; 16]);
        let actions = s.from_radio(ch0.into_bytes(), now + 12);
        ack_first_write(&s, &actions, now + 13);

        // Now SyncNextMessage is active! Burst 20,000 messages via public from_radio_buffered + flush_db.
        let total = 20_000usize;
        let chunk = 1_000usize;
        let mut first_ms = 0u128;
        let mut last_ms = 0u128;

        for batch_idx in 0..(total / chunk) {
            let t0 = Instant::now();
            for j in 0..chunk {
                let n = batch_idx * chunk + j;
                let f = build_channel_msg(
                    0,
                    (now / 1000) as u32 + n as u32,
                    &format!("Alice: Stress message #{n} over LoRa mesh"),
                );
                let actions = s.from_radio_buffered(f, now + 100 + n as i64);
                ack_first_write(&s, &actions, now + 100 + n as i64);
            }
            let _ = s.flush_db();
            let elapsed = t0.elapsed().as_millis();
            if batch_idx == 0 {
                first_ms = elapsed;
            }
            if batch_idx == (total / chunk) - 1 {
                last_ms = elapsed;
            }
        }

        assert_eq!(s.total_message_count(), total as u32);
        // Must stay strictly linear (last 1K batch not significantly slower than first 1K batch)
        assert!(
            last_ms <= first_ms.max(25) * 4,
            "nonlinear slowdown detected: first_1k={first_ms}ms, last_1k={last_ms}ms"
        );

        // Verify fast reopen of 20,000 messages from SQLite
        let t_open = Instant::now();
        let s2 = Session::new(path, "Ommesh".into());
        assert_eq!(s2.total_message_count(), total as u32);
        assert!(t_open.elapsed().as_millis() < 2000, "reopen too slow");
    }

    #[test]
    fn rust_routing_engine_full_lifecycle_sqlite_persistence_and_benchmark() {
        use meshcore_protocol::codes::{
            CMD_ADD_UPDATE_CONTACT, CMD_SEND_TRACE_PATH, PUSH_LOG_RX_DATA, PUSH_TRACE_DATA,
            RESP_CONTACT, RESP_SENT,
        };
        let sent_frame = || {
            let mut w = ByteWriter::new();
            w.u8(RESP_SENT).u8(0).u32(1).u32(1000);
            w.into_bytes()
        };
        let path = crate::store::scratch("session-rust-routing");
        let now = 1_730_000_600_000i64;

        let rep_a = [0xAAu8; 32];
        let rep_b = [0xBBu8; 32];
        let bob = [0xDDu8; 32];
        let rep_a_hex = hex_of(&rep_a);
        let rep_b_hex = hex_of(&rep_b);
        let bob_hex = hex_of(&bob);

        let build_contact = |pk: &[u8; 32], kind: u8, path_len: u8, hops: &[u8], name: &str, lat: i32, lon: i32| {
            let mut w = ByteWriter::new();
            let mut path_buf = [0u8; 64];
            path_buf[..hops.len()].copy_from_slice(hops);
            let mut name_buf = [0u8; 32];
            let nb = name.as_bytes();
            name_buf[..nb.len().min(32)].copy_from_slice(&nb[..nb.len().min(32)]);
            w.u8(RESP_CONTACT)
                .bytes(pk)
                .u8(kind)
                .u8(0)
                .u8(path_len)
                .bytes(&path_buf)
                .bytes(&name_buf)
                .u32(1_700_000_000)
                .i32(lat)
                .i32(lon)
                .u32(1_700_000_000);
            w.into_bytes()
        };

        {
            let s = Session::new(path.clone(), "Ommesh".into());
            let actions = s.connect(now);
            ack_first_write(&s, &actions, now);
            let actions = s.from_radio(build_self_info("SelfNode"), now + 1);
            ack_first_write(&s, &actions, now + 2);

            let mut dev = ByteWriter::new();
            dev.u8(RESP_DEVICE_INFO)
                .u8(14)
                .u8(100)
                .u8(1)
                .u32(0)
                .bytes(&[0u8; 12])
                .bytes(&[0u8; 40])
                .bytes(&[0u8; 20]);
            let actions = s.from_radio(dev.into_bytes(), now + 3);
            ack_first_write(&s, &actions, now + 4);
            let actions = s.from_radio(vec![RESP_OK], now + 5);
            ack_first_write(&s, &actions, now + 6);

            let mut cs = ByteWriter::new();
            cs.u8(RESP_CONTACTS_START).u32(3);
            s.from_radio(cs.into_bytes(), now + 7);
            s.from_radio(build_contact(&rep_a, 2, 0, &[], "RepA", 55_760_000, 37_620_000), now + 7);
            s.from_radio(build_contact(&rep_b, 2, 0, &[], "RepB", 55_780_000, 37_650_000), now + 7);
            s.from_radio(build_contact(&bob, 1, 1, &[0xAA], "Bob", 55_800_000, 37_700_000), now + 7);
            let mut ce = ByteWriter::new();
            ce.u8(RESP_END_OF_CONTACTS).u32(3);
            let actions = s.from_radio(ce.into_bytes(), now + 8);
            ack_first_write(&s, &actions, now + 9);
            let mut batt = ByteWriter::new();
            batt.u8(RESP_BATT_AND_STORAGE).u16(4000).u32(10).u32(512);
            let actions = s.from_radio(batt.into_bytes(), now + 10);
            ack_first_write(&s, &actions, now + 11);
            let actions = s.from_radio(vec![RESP_DEFAULT_FLOOD_SCOPE, 0], now + 11);
            ack_first_write(&s, &actions, now + 11);
            let mut ch0 = ByteWriter::new();
            ch0.u8(RESP_CHANNEL_INFO).u8(0).bytes(&[b'P'; 32]).bytes(&[1u8; 16]);
            let actions = s.from_radio(ch0.into_bytes(), now + 12);
            ack_first_write(&s, &actions, now + 13);
            s.from_radio(vec![RESP_NO_MORE_MESSAGES], now + 14);

            // Feed a flooded advert packet from Bob via RepB so LinkBook learns the detour Self <-> RepB <-> Bob
            let mut raw_pkt = Vec::new();
            // Header: route_type=1 (FLOOD), payload_type=4 (ADVERT), version=0 -> (0<<6)|(4<<2)|1 = 0x11
            raw_pkt.push(0x11);
            raw_pkt.push(1); // 1 hop, 1-byte hash
            raw_pkt.push(0xBB); // via RepB
            raw_pkt.extend_from_slice(&bob); // origin pubkey
            let mut log_rx = ByteWriter::new();
            log_rx.u8(PUSH_LOG_RX_DATA).i8(24).i8(-85).bytes(&raw_pkt);
            s.from_radio(log_rx.into_bytes(), now + 50);

            assert!(s.routing_stats().link_book_entries >= 2);

            // Start full 5-round check on Bob (currently routed via RepA)
            let actions = s.routing_ping(bob_hex.clone(), None, now + 100);
            assert!(actions.iter().any(|a| matches!(a, SessionAction::RoutingChanged)));
            let trace1_timer = actions.iter().find_map(|a| match a {
                SessionAction::SetTimer { timer_id, millis } if *millis >= 3800 => Some(*timer_id),
                _ => None,
            }).expect("round 0 trace timer");
            ack_first_write(&s, &actions, now + 101);
            s.from_radio(sent_frame(), now + 102);

            // Round 0 times out -> waits GAP_MS (300ms)
            let actions = s.timeout(trace1_timer, now + 6_000);
            let gap1 = actions.iter().find_map(|a| match a {
                SessionAction::SetTimer { timer_id, millis } if *millis == 300 => Some(*timer_id),
                _ => None,
            }).expect("gap before round 1");

            // Round 1 fires and also times out -> early-stop after 2 fails -> locate break (1 hop -> break at 0) -> detour via RepB!
            let actions = s.timeout(gap1, now + 6_300);
            let trace2_timer = actions.iter().find_map(|a| match a {
                SessionAction::SetTimer { timer_id, millis } if *millis >= 3800 => Some(*timer_id),
                _ => None,
            }).expect("round 1 trace timer");
            ack_first_write(&s, &actions, now + 6_301);
            s.from_radio(sent_frame(), now + 6_302);

            // Round 1 times out -> triggers break locate + detour search -> sends trace via RepB!
            let actions = s.timeout(trace2_timer, now + 12_000);
            let detour_frame = actions.iter().find_map(|a| match a {
                SessionAction::SendFrame { frame, .. } if frame[0] == CMD_SEND_TRACE_PATH => Some(frame.clone()),
                _ => None,
            }).expect("detour trace frame via RepB");
            let detour_tag = u32::from_le_bytes([detour_frame[1], detour_frame[2], detour_frame[3], detour_frame[4]]);
            assert_eq!(detour_frame[10], 0xBB, "detour must probe RepB (0xBB)");
            ack_first_write(&s, &actions, now + 12_001);
            s.from_radio(sent_frame(), now + 12_002);

            // Reply with PUSH_TRACE_DATA for detour -> should auto-save new route via RepB!
            let mut tr = ByteWriter::new();
            tr.u8(PUSH_TRACE_DATA)
                .u8(0) // reserved
                .u8(1) // path_len = 1 byte
                .u8(0) // flags
                .u32(detour_tag)
                .u32(0) // auth
                .u8(0xBB) // hash
                .i8(20) // out snr = +5.0
                .i8(16); // back snr = +4.0
            let actions = s.from_radio(tr.into_bytes(), now + 12_400);
            assert!(
                actions.iter().any(|a| matches!(a, SessionAction::SendFrame { frame, .. } if frame[0] == CMD_ADD_UPDATE_CONTACT)),
                "detour success must persist new route to radio"
            );

            let snap_json = s.routing_snapshot_json();
            assert!(snap_json.contains("\"found\":true"));

            // Measure overlay & relay choices latency through UniFFI
            let t0 = Instant::now();
            for _ in 0..100 {
                let ov = s.routing_overlay_json(Some(bob_hex.clone()), now + 13_000, true);
                assert!(ov.contains("\"lines\""));
            }
            let ov_us = t0.elapsed().as_micros() as f64 / 100.0;

            let t1 = Instant::now();
            for _ in 0..100 {
                let rc = s.routing_relay_choices_json("self".into(), bob_hex.clone(), vec![], String::new(), 1, now + 13_000);
                assert!(rc.contains(&rep_b_hex));
            }
            let rc_us = t1.elapsed().as_micros() as f64 / 100.0;

            eprintln!(
                "[BENCH session_ffi] full detour lifecycle OK | link_book={} entries ({} bytes) | overlay_ffi={:.1}us | relay_choices_ffi={:.1}us",
                s.routing_stats().link_book_entries,
                s.routing_stats().link_book_heap_bytes,
                ov_us,
                rc_us
            );
            let _ = rep_a_hex;
        }

        // Reopen Session from SQLite and verify LinkBook survived restart!
        let s2 = Session::new(path, "Ommesh".into());
        assert!(
            s2.routing_stats().link_book_entries >= 2,
            "LinkBook must persist in SQLite routing_link_books table across restarts"
        );
    }

    fn hex_of(bytes: &[u8]) -> String {
        bytes.iter().map(|b| format!("{b:02x}")).collect()
    }

    fn make_test_message(id: &str, conv: &str, text: &str, ts: u32, attempt: u8) -> MessageRecord {
        MessageRecord {
            id: id.to_string(),
            conversation: conv.to_string(),
            direction: MessageDirection::Out,
            text: text.to_string(),
            sender_name: Some("SelfNode".to_string()),
            timestamp: ts,
            received_at: i64::from(ts) * 1000,
            snr: None,
            hops: None,
            status: MessageStatus::Sent,
            ack_tag: Some(42),
            round_trip_ms: None,
            error: None,
            reactions: Vec::new(),
            attempt,
        }
    }

    fn read_seq_order(conn: &Connection) -> Vec<(i64, String, u32, u8)> {
        let mut stmt = conn
            .prepare("SELECT seq, id, timestamp, attempt FROM messages ORDER BY seq ASC")
            .unwrap();
        stmt.query_map([], |r| {
            Ok((
                r.get::<_, i64>(0)?,
                r.get::<_, String>(1)?,
                r.get::<_, i64>(2)? as u32,
                r.get::<_, i64>(3)? as u8,
            ))
        })
        .unwrap()
        .map(|r| r.unwrap())
        .collect()
    }

    #[test]
    fn retry_persists_timestamp_and_attempt_and_preserves_seq_order_across_reopen() {
        let path = crate::store::scratch("session-retry-attempt-ts");
        let now = 1_730_000_500_000i64;
        let retry1_ms = now + 60_000;
        let retry2_ms = now + 180_000;

        let (ids_before, seqs_before) = {
            let s = Session::new(path.clone(), "Ommesh".into());
            let actions = s.connect(now);
            ack_first_write(&s, &actions, now);
            let actions = s.from_radio(build_self_info("RetryNode"), now + 1);
            ack_first_write(&s, &actions, now + 2);

            let mut dev = ByteWriter::new();
            dev.u8(RESP_DEVICE_INFO)
                .u8(14)
                .u8(100)
                .u8(1)
                .u32(0)
                .bytes(&[0u8; 12])
                .bytes(&[0u8; 40])
                .bytes(&[0u8; 20]);
            let actions = s.from_radio(dev.into_bytes(), now + 3);
            ack_first_write(&s, &actions, now + 4);
            let actions = s.from_radio(vec![RESP_OK], now + 5);
            ack_first_write(&s, &actions, now + 6);
            let mut cs = ByteWriter::new();
            cs.u8(RESP_CONTACTS_START).u32(0);
            s.from_radio(cs.into_bytes(), now + 7);
            let mut ce = ByteWriter::new();
            ce.u8(RESP_END_OF_CONTACTS).u32(0);
            let actions = s.from_radio(ce.into_bytes(), now + 8);
            ack_first_write(&s, &actions, now + 9);
            let mut batt = ByteWriter::new();
            batt.u8(RESP_BATT_AND_STORAGE).u16(4000).u32(10).u32(512);
            let actions = s.from_radio(batt.into_bytes(), now + 10);
            ack_first_write(&s, &actions, now + 11);
            let actions = s.from_radio(vec![RESP_DEFAULT_FLOOD_SCOPE, 0], now + 11);
            ack_first_write(&s, &actions, now + 11);
            let mut ch0 = ByteWriter::new();
            ch0.u8(RESP_CHANNEL_INFO)
                .u8(0)
                .bytes(&[b'P'; 32])
                .bytes(&[1u8; 16]);
            let actions = s.from_radio(ch0.into_bytes(), now + 12);
            ack_first_write(&s, &actions, now + 13);
            s.from_radio(vec![RESP_NO_MORE_MESSAGES], now + 14);

            // Send three messages so m2 is in the middle.
            let a1 = s.send_channel(0, "first".into(), now + 1_000);
            ack_first_write(&s, &a1, now + 1_001);
            s.from_radio(vec![RESP_OK], now + 1_002);

            let a2 = s.send_channel(0, "second".into(), now + 2_000);
            ack_first_write(&s, &a2, now + 2_001);
            s.from_radio(vec![RESP_OK], now + 2_002);

            let a3 = s.send_channel(0, "third".into(), now + 3_000);
            ack_first_write(&s, &a3, now + 3_001);
            s.from_radio(vec![RESP_OK], now + 3_002);

            let msgs = s.all_messages_page(0, 10);
            assert_eq!(msgs.len(), 3);
            let ids: Vec<String> = msgs.iter().map(|m| m.id.clone()).collect();
            let seqs: Vec<i64> = {
                let conn = Connection::open(&path).unwrap();
                read_seq_order(&conn).into_iter().map(|r| r.0).collect()
            };
            assert_eq!(seqs.len(), 3);

            // Retry the middle message twice with advancing timestamps.
            let r1 = s.retry_message("ch:0".into(), ids[1].clone(), false, retry1_ms);
            ack_first_write(&s, &r1, retry1_ms + 1);
            s.from_radio(vec![RESP_OK], retry1_ms + 2);

            let r2 = s.retry_message("ch:0".into(), ids[1].clone(), false, retry2_ms);
            ack_first_write(&s, &r2, retry2_ms + 1);
            s.from_radio(vec![RESP_OK], retry2_ms + 2);
            let _ = s.flush_db();
            (ids, seqs)
        };

        // Check SQLite directly: seq values and order must be unchanged, timestamp & attempt updated.
        let conn = Connection::open(&path).unwrap();
        let rows = read_seq_order(&conn);
        assert_eq!(rows.len(), 3);
        assert_eq!(
            rows.iter().map(|r| r.0).collect::<Vec<_>>(),
            seqs_before,
            "seq must not change on update"
        );
        assert_eq!(
            rows.iter().map(|r| r.1.clone()).collect::<Vec<_>>(),
            ids_before,
            "message ordering must be preserved"
        );
        assert_eq!(rows[1].2, (retry2_ms / 1000) as u32);
        assert_eq!(rows[1].3, 2);
        drop(conn);

        // Reopen Session from SQLite and verify snapshot reflects persisted timestamp + attempt + order.
        let s2 = Session::new(path, "Ommesh".into());
        let snap: SessionSnapshot = serde_json::from_str(&s2.snapshot_json()).unwrap();
        let ch0 = snap.messages.get("ch:0").unwrap();
        assert_eq!(
            ch0.iter().map(|m| m.id.clone()).collect::<Vec<_>>(),
            ids_before
        );
        assert_eq!(ch0[0].attempt, 0);
        assert_eq!(ch0[1].attempt, 2);
        assert_eq!(ch0[1].timestamp, (retry2_ms / 1000) as u32);
        assert_eq!(ch0[2].attempt, 0);
    }

    #[test]
    fn additive_migration_upgrades_legacy_messages_table_without_attempt_column() {
        let path = crate::store::scratch("session-migrate-attempt-col");

        // Create an older SQLite database lacking both reactions_json and attempt columns.
        {
            let conn = Connection::open(&path).unwrap();
            conn.execute_batch(
                "CREATE TABLE session_meta (
                     id INTEGER PRIMARY KEY CHECK (id = 1),
                     meta_json TEXT NOT NULL,
                     updated_at INTEGER NOT NULL
                 );
                 CREATE TABLE messages (
                     seq INTEGER PRIMARY KEY AUTOINCREMENT,
                     id TEXT NOT NULL UNIQUE,
                     conversation TEXT NOT NULL,
                     direction INTEGER NOT NULL,
                     text TEXT NOT NULL,
                     sender_name TEXT,
                     timestamp INTEGER NOT NULL,
                     received_at INTEGER NOT NULL,
                     snr REAL,
                     hops INTEGER,
                     status INTEGER NOT NULL,
                     ack_tag INTEGER,
                     round_trip_ms INTEGER,
                     error TEXT
                 );
                 CREATE TABLE unread (
                     conversation TEXT PRIMARY KEY,
                     count INTEGER NOT NULL
                 );",
            )
            .unwrap();
            let meta_json = serde_json::to_string(&MetaSnapshot::default()).unwrap();
            conn.execute(
                "INSERT INTO session_meta (id, meta_json, updated_at) VALUES (1, ?1, 100)",
                params![meta_json],
            )
            .unwrap();
            conn.execute(
                "INSERT INTO messages
                 (id, conversation, direction, text, sender_name, timestamp, received_at,
                  snr, hops, status, ack_tag, round_trip_ms, error)
                 VALUES ('legacy-1', 'ch:0', 1, 'old message', 'OldNode', 1700000000, 1700000000000,
                         NULL, NULL, 1, NULL, NULL, NULL)",
                [],
            )
            .unwrap();
        }

        // Open Session on the legacy DB: open_db must add reactions_json and attempt in place.
        {
            let s = Session::new(path.clone(), "Ommesh".into());
            let snap: SessionSnapshot = serde_json::from_str(&s.snapshot_json()).unwrap();
            let ch0 = snap.messages.get("ch:0").unwrap();
            assert_eq!(ch0.len(), 1);
            assert_eq!(ch0[0].id, "legacy-1");
            assert_eq!(ch0[0].text, "old message");
            assert_eq!(ch0[0].attempt, 0);

            // Retry the legacy message to verify writing attempt works after migration.
            let _ = s.retry_message("ch:0".into(), "legacy-1".into(), false, 1_750_000_000_000);
            let _ = s.flush_db();
        }

        // Verify schema has both columns and updated attempt persisted cleanly.
        let conn = Connection::open(&path).unwrap();
        let mut cols = Vec::new();
        {
            let mut stmt = conn.prepare("PRAGMA table_info(messages)").unwrap();
            let mut rows = stmt.query([]).unwrap();
            while let Some(row) = rows.next().unwrap() {
                cols.push(row.get::<_, String>(1).unwrap());
            }
        }
        assert!(cols.iter().any(|c| c == "reactions_json"));
        assert!(cols.iter().any(|c| c == "attempt"));
        let rows = read_seq_order(&conn);
        assert_eq!(rows.len(), 1);
        assert_eq!(rows[0].1, "legacy-1");
        assert_eq!(rows[0].2, 1_750_000_000);
        assert_eq!(rows[0].3, 1);
    }

    #[test]
    fn storage_buffer_coalescing_and_apply_storage_ops_preserve_order_and_handle_all_ops() {
        let mut conn = open_db(":memory:").unwrap();
        let rk = "22".repeat(32);

        // Batch 1: upserts, folded update, delete, unread, extra, meta.
        let mut buf = StorageBuffer::new();
        let m1 = make_test_message("m1", "ch:0", "one", 100, 0);
        let m2 = make_test_message("m2", "ch:0", "two", 101, 0);
        let m3 = make_test_message("m3", "ch:0", "three", 102, 0);
        let m4 = make_test_message("m4", "ch:0", "four", 103, 0);
        let mut m2_updated = m2.clone();
        m2_updated.timestamp = 201;
        m2_updated.attempt = 2;
        m2_updated.status = MessageStatus::Delivered;

        for m in [&m1, &m2, &m3, &m4] {
            buf.push(StorageOp::UpsertMessage {
                id: m.id.clone(),
                conversation: m.conversation.clone(),
                payload_json: serde_json::to_string(m).unwrap(),
            });
        }
        buf.push(StorageOp::UpdateMessage {
            id: m2_updated.id.clone(),
            conversation: m2_updated.conversation.clone(),
            payload_json: serde_json::to_string(&m2_updated).unwrap(),
        });
        buf.push(StorageOp::DeleteMessages {
            ids: vec!["m3".into()],
        });
        buf.push(StorageOp::SetUnread {
            conversation: "ch:0".into(),
            count: 3,
        });
        buf.push(StorageOp::PutExtra {
            key: "routing_links".into(),
            value_json: r#"[{"a":"aa","b":"bb"}]"#.into(),
        });
        let meta_json = serde_json::to_string(&MetaSnapshot::default()).unwrap();
        buf.push(StorageOp::PutMeta { meta_json });

        assert!(buf.should_flush(DEFAULT_BUFFERED_FLUSH_THRESHOLD));
        let ops = buf.drain_ops();
        apply_storage_ops(&mut conn, &rk, &ops).unwrap();

        let rows1 = read_seq_order(&conn);
        assert_eq!(
            rows1,
            vec![
                (rows1[0].0, "m1".to_string(), 100, 0),
                (rows1[1].0, "m2".to_string(), 201, 2),
                (rows1[2].0, "m4".to_string(), 103, 0),
            ]
        );
        let seq_m1 = rows1[0].0;
        let seq_m2 = rows1[1].0;
        let seq_m4 = rows1[2].0;
        assert_eq!(
            load_link_book_from_db(&conn, &rk).unwrap().as_deref(),
            Some(r#"[{"a":"aa","b":"bb"}]"#)
        );

        // Batch 2: re-upsert m1 and update m2 (must NOT alter seq!), add ch:1 then clear it, delete extra.
        let mut m1_v2 = m1.clone();
        m1_v2.text = "one-edited".into();
        m1_v2.attempt = 1;
        m1_v2.timestamp = 300;
        let mut m2_v3 = m2_updated.clone();
        m2_v3.timestamp = 305;
        m2_v3.attempt = 3;
        let m5 = make_test_message("m5", "ch:1", "ephemeral", 105, 0);

        buf.push(StorageOp::UpsertMessage {
            id: m1_v2.id.clone(),
            conversation: m1_v2.conversation.clone(),
            payload_json: serde_json::to_string(&m1_v2).unwrap(),
        });
        buf.push(StorageOp::UpdateMessage {
            id: m2_v3.id.clone(),
            conversation: m2_v3.conversation.clone(),
            payload_json: serde_json::to_string(&m2_v3).unwrap(),
        });
        buf.push(StorageOp::UpsertMessage {
            id: m5.id.clone(),
            conversation: m5.conversation.clone(),
            payload_json: serde_json::to_string(&m5).unwrap(),
        });
        buf.push(StorageOp::ClearConversation {
            conversation: "ch:1".into(),
        });
        buf.push(StorageOp::DeleteExtra {
            key: "routing_links".into(),
        });

        let ops2 = buf.drain_ops();
        apply_storage_ops(&mut conn, &rk, &ops2).unwrap();

        let rows2 = read_seq_order(&conn);
        assert_eq!(
            rows2,
            vec![
                (seq_m1, "m1".to_string(), 300, 1),
                (seq_m2, "m2".to_string(), 305, 3),
                (seq_m4, "m4".to_string(), 103, 0),
            ],
            "ON CONFLICT DO UPDATE and UPDATE must preserve AUTOINCREMENT seq order"
        );
        assert!(load_link_book_from_db(&conn, &rk).unwrap().is_none());

        // Batch 3: ReplaceAll replaces messages & unread atomically.
        let mut unread = BTreeMap::new();
        unread.insert("ch:0".into(), 7);
        let m_fresh = make_test_message("fresh-1", "ch:0", "fresh", 500, 1);
        buf.push(StorageOp::ReplaceAll {
            meta_json: serde_json::to_string(&MetaSnapshot::default()).unwrap(),
            messages: vec![StoredMessageBlob {
                id: m_fresh.id.clone(),
                conversation: m_fresh.conversation.clone(),
                payload_json: serde_json::to_string(&m_fresh).unwrap(),
            }],
            unread,
        });
        let ops3 = buf.drain_ops();
        apply_storage_ops(&mut conn, &rk, &ops3).unwrap();
        let loaded = load_all_messages(&conn).unwrap();
        assert_eq!(loaded.get("ch:0").unwrap().len(), 1);
        assert_eq!(loaded.get("ch:0").unwrap()[0].id, "fresh-1");
        assert_eq!(loaded.get("ch:0").unwrap()[0].attempt, 1);
        let mut loaded_unread = BTreeMap::new();
        load_unread_into(&conn, &mut loaded_unread).unwrap();
        assert_eq!(loaded_unread.get("ch:0"), Some(&7));

        // Batch 4: ForgetRadio wipes matching radio's rows.
        buf.push(StorageOp::ForgetRadio {
            radio_key: rk.clone(),
        });
        let ops4 = buf.drain_ops();
        apply_storage_ops(&mut conn, &rk, &ops4).unwrap();
        assert!(load_all_messages(&conn).unwrap().is_empty());
        assert!(load_normalized(&conn).unwrap().is_none());
    }

    #[test]
    fn export_history_json_and_restore_backup_json_roundtrip() {
        use meshcore_domain::history::{read_history, HISTORY_FORMAT, HISTORY_VERSION};
        use meshcore_protocol::codes::RESP_CONTACT;

        let path_src = crate::store::scratch("session-history-export-src");
        let path_dst = crate::store::scratch("session-history-export-dst");
        let path_legacy = crate::store::scratch("session-history-legacy-snap");
        let now = 1_790_000_000_000i64;
        let bob = [0xBBu8; 32];
        let bob_hex = hex_of(&bob);

        let build_contact = |pk: &[u8; 32], name: &str| {
            let mut w = ByteWriter::new();
            let path_buf = [0u8; 64];
            let mut name_buf = [0u8; 32];
            let nb = name.as_bytes();
            name_buf[..nb.len().min(32)].copy_from_slice(&nb[..nb.len().min(32)]);
            w.u8(RESP_CONTACT)
                .bytes(pk)
                .u8(ADV_TYPE_CHAT)
                .u8(0)
                .u8(OUT_PATH_UNKNOWN)
                .bytes(&path_buf)
                .bytes(&name_buf)
                .u32(1_789_999_000)
                .i32(55_760_000)
                .i32(37_620_000)
                .u32(1_789_999_000);
            w.into_bytes()
        };

        let (history_json, legacy_snapshot_json) = {
            let s = Session::new(path_src.clone(), "Ommesh".into());
            // Before self_info is received, export_history_json returns None.
            assert!(s.export_history_json("Ommesh Test".into(), now).is_none());

            let actions = s.connect(now);
            ack_first_write(&s, &actions, now);
            let actions = s.from_radio(build_self_info("ExportNode"), now + 1);
            ack_first_write(&s, &actions, now + 2);

            let mut dev = ByteWriter::new();
            dev.u8(RESP_DEVICE_INFO)
                .u8(14)
                .u8(100)
                .u8(1)
                .u32(0)
                .bytes(&[0u8; 12])
                .bytes(&[0u8; 40])
                .bytes(&[0u8; 20]);
            let actions = s.from_radio(dev.into_bytes(), now + 3);
            ack_first_write(&s, &actions, now + 4);
            let actions = s.from_radio(vec![RESP_OK], now + 5);
            ack_first_write(&s, &actions, now + 6);
            let mut cs = ByteWriter::new();
            cs.u8(RESP_CONTACTS_START).u32(1);
            s.from_radio(cs.into_bytes(), now + 7);
            s.from_radio(build_contact(&bob, "Bob"), now + 7);
            let mut ce = ByteWriter::new();
            ce.u8(RESP_END_OF_CONTACTS).u32(1);
            let actions = s.from_radio(ce.into_bytes(), now + 8);
            ack_first_write(&s, &actions, now + 9);
            let mut batt = ByteWriter::new();
            batt.u8(RESP_BATT_AND_STORAGE).u16(4000).u32(10).u32(512);
            let actions = s.from_radio(batt.into_bytes(), now + 10);
            ack_first_write(&s, &actions, now + 11);
            let actions = s.from_radio(vec![RESP_DEFAULT_FLOOD_SCOPE, 0], now + 11);
            ack_first_write(&s, &actions, now + 11);
            let mut ch0 = ByteWriter::new();
            let mut ch_name = [0u8; 32];
            ch_name[..6].copy_from_slice(b"Public");
            ch0.u8(RESP_CHANNEL_INFO)
                .u8(0)
                .bytes(&ch_name)
                .bytes(&[0x11u8; 16]);
            let actions = s.from_radio(ch0.into_bytes(), now + 12);
            ack_first_write(&s, &actions, now + 13);
            s.from_radio(vec![RESP_NO_MORE_MESSAGES], now + 14);

            // Outgoing channel message, incoming channel message (via PUSH_MSG_WAITING), and outgoing direct message.
            let a1 = s.send_channel(0, "hello public".into(), now + 1_000);
            ack_first_write(&s, &a1, now + 1_001);
            s.from_radio(vec![RESP_OK], now + 1_002);

            let pw = s.from_radio(vec![PUSH_MSG_WAITING], now + 1_900);
            ack_first_write(&s, &pw, now + 1_901);
            let recv_a = s.from_radio(
                build_channel_msg(0, (now / 1000) as u32 + 2, "Alice: hi from lora"),
                now + 2_000,
            );
            ack_first_write(&s, &recv_a, now + 2_001);
            s.from_radio(vec![RESP_NO_MORE_MESSAGES], now + 2_002);

            let a3 = s.send_direct(bob_hex.clone(), "hey bob".into(), now + 3_000);
            ack_first_write(&s, &a3, now + 3_001);
            let mut sent = ByteWriter::new();
            sent.u8(RESP_SENT).u8(0).u32(99).u32(2000);
            s.from_radio(sent.into_bytes(), now + 3_002);

            let hist = s
                .export_history_json("Ommesh Test".into(), now + 5_000)
                .expect("export_history_json must succeed once self_info exists");
            let legacy = s.snapshot_json();
            (hist, legacy)
        };

        // Strictly validate exported JSON with meshcore_domain::history::read_history.
        let val: serde_json::Value = serde_json::from_str(&history_json).unwrap();
        let parsed = read_history(&val).expect("exported JSON must be valid ommesh-history v1");
        assert_eq!(parsed.format, HISTORY_FORMAT);
        assert_eq!(parsed.version, HISTORY_VERSION);
        assert_eq!(parsed.radio.key, "22".repeat(32));
        assert_eq!(parsed.radio.name.as_deref(), Some("ExportNode"));
        assert_eq!(parsed.channels.len(), 1);
        assert_eq!(parsed.channels[0].name, "Public");
        assert_eq!(parsed.channels[0].secret, "11".repeat(16));
        assert_eq!(parsed.contacts.len(), 1);
        assert_eq!(parsed.contacts[0].name.as_deref(), Some("Bob"));
        assert_eq!(parsed.messages.len(), 3);

        // Round-trip into a brand-new SQLite-backed Session via restore_backup_json.
        {
            let s_dst = Session::new(path_dst.clone(), "Ommesh".into());
            let actions = s_dst.restore_backup_json(history_json.clone());
            assert!(
                actions
                    .iter()
                    .filter(|a| matches!(a, SessionAction::MessageAdded { .. }))
                    .count()
                    == 3
            );
            assert_eq!(s_dst.total_message_count(), 3);

            // Re-importing the exact same history (or wrapped in ommesh-backup) must deduplicate cleanly.
            let wrapped = format!(
                r#"{{"format":"ommesh-backup","version":1,"history":{history_json}}}"#
            );
            let dup_actions = s_dst.restore_backup_json(wrapped);
            assert_eq!(
                dup_actions
                    .iter()
                    .filter(|a| matches!(a, SessionAction::MessageAdded { .. }))
                    .count(),
                0
            );
            assert_eq!(s_dst.total_message_count(), 3);
        }

        // Reopen destination DB from disk and verify contacts, channels, and messages persisted.
        let s_reopen = Session::new(path_dst, "Ommesh".into());
        assert_eq!(s_reopen.total_message_count(), 3);
        let meta: MetaSnapshot = serde_json::from_str(&s_reopen.meta_snapshot_json()).unwrap();
        assert_eq!(meta.contacts.len(), 1);
        assert_eq!(meta.contacts[0].name, "Bob");
        assert_eq!(meta.channels.len(), 1);
        assert_eq!(meta.channels[0].secret, "11".repeat(16));
        let texts: Vec<String> = s_reopen
            .all_messages_page(0, 10)
            .into_iter()
            .map(|m| m.text)
            .collect();
        assert!(texts.contains(&"hello public".to_string()));
        assert!(texts.contains(&"hi from lora".to_string()));
        assert!(texts.contains(&"hey bob".to_string()));

        // Verify different-radio history is rejected when session already has another self_info.
        {
            let other = Session::new(":memory:".into(), "Ommesh".into());
            let actions = other.connect(now);
            ack_first_write(&other, &actions, now);
            let mut w = ByteWriter::new();
            w.u8(RESP_SELF_INFO)
                .u8(ADV_TYPE_CHAT)
                .i8(20)
                .i8(22)
                .bytes(&[0x99u8; 32])
                .i32(0)
                .i32(0)
                .u8(0)
                .u8(0)
                .u8(0)
                .u8(0)
                .u32(869_525)
                .u32(250_000)
                .u8(11)
                .u8(5)
                .string("OtherNode");
            other.from_radio(w.into_bytes(), now + 1);
            let rejected = other.restore_backup_json(history_json.clone());
            assert!(
                rejected
                    .iter()
                    .any(|a| matches!(a, SessionAction::Log { line } if line.contains("belongs to radio")))
            );
            assert_eq!(other.total_message_count(), 0);
        }

        // Verify legacy SessionSnapshot JSON path remains 100% backward compatible.
        let s_legacy = Session::new(path_legacy, "Ommesh".into());
        let actions = s_legacy.restore_backup_json(legacy_snapshot_json);
        assert!(actions.iter().any(|a| matches!(a, SessionAction::StateChanged)));
        assert_eq!(s_legacy.total_message_count(), 3);

        // Verify domain_history_file_name helper.
        assert_eq!(
            crate::domain_ffi::domain_history_file_name("Export Node/1".into(), now, 0),
            "ommesh-Export-Node-1-2026-09-21.json"
        );
    }

    #[test]
    fn restore_backup_json_remaps_colliding_ids_across_and_within_conversations() {
        let db_path = crate::store::scratch("session-history-id-collision");
        let self_key = "22".repeat(32);
        let bob_key = "bb".repeat(32);
        let ch_secret = "11".repeat(16);

        let initial_history = serde_json::json!({
            "format": "ommesh-history",
            "version": 1,
            "radio": { "key": self_key, "name": "MyNode" },
            "channels": [{ "name": "Public", "secret": ch_secret }],
            "contacts": [{ "key": bob_key, "name": "Bob", "kind": "chat" }],
            "messages": [
                {
                    "id": "m1",
                    "chat": { "channel": ch_secret },
                    "direction": "in",
                    "text": "existing channel msg",
                    "sentAt": "2026-09-21T10:00:00Z",
                    "receivedAt": "2026-09-21T10:00:00Z",
                    "from": { "name": "Alice" }
                }
            ]
        })
        .to_string();

        let colliding_import = serde_json::json!({
            "format": "ommesh-history",
            "version": 1,
            "radio": { "key": self_key, "name": "MyNode" },
            "channels": [{ "name": "Public", "secret": ch_secret }],
            "contacts": [{ "key": bob_key, "name": "Bob", "kind": "chat" }],
            "messages": [
                {
                    "id": "m1",
                    "chat": { "contact": bob_key },
                    "direction": "in",
                    "text": "distinct bob dm with colliding m1 id",
                    "sentAt": "2026-09-21T10:05:00Z",
                    "receivedAt": "2026-09-21T10:05:00Z",
                    "from": { "name": "Bob", "key": &bob_key[..12] }
                },
                {
                    "id": "dup",
                    "chat": { "channel": ch_secret },
                    "direction": "in",
                    "text": "first dup channel msg",
                    "sentAt": "2026-09-21T10:06:00Z",
                    "receivedAt": "2026-09-21T10:06:00Z",
                    "from": { "name": "Carol" }
                },
                {
                    "id": "dup",
                    "chat": { "channel": ch_secret },
                    "direction": "in",
                    "text": "second dup channel msg",
                    "sentAt": "2026-09-21T10:07:00Z",
                    "receivedAt": "2026-09-21T10:07:00Z",
                    "from": { "name": "Dave" }
                }
            ]
        })
        .to_string();

        {
            let s = Session::new(db_path.clone(), "Ommesh".into());
            s.restore_backup_json(initial_history);
            assert_eq!(s.total_message_count(), 1);
            let actions = s.restore_backup_json(colliding_import);
            let added = actions
                .iter()
                .filter(|a| matches!(a, SessionAction::MessageAdded { .. }))
                .count();
            assert_eq!(added, 3, "all 3 distinct imported messages must be added");
            assert_eq!(s.total_message_count(), 4);
        }

        // Reopen SQLite from disk and verify ALL 4 messages exist intact with distinct IDs.
        let s_reopen = Session::new(db_path, "Ommesh".into());
        assert_eq!(s_reopen.total_message_count(), 4);
        let all = s_reopen.all_messages_page(0, 20);
        assert_eq!(all.len(), 4);
        let ids: std::collections::HashSet<&str> = all.iter().map(|m| m.id.as_str()).collect();
        assert_eq!(ids.len(), 4, "all 4 persisted messages must have distinct IDs");

        let ch_msgs: Vec<&FfiMessage> = all.iter().filter(|m| m.conversation == "ch:0").collect();
        assert_eq!(ch_msgs.len(), 3);
        let ch_texts: Vec<&str> = ch_msgs.iter().map(|m| m.text.as_str()).collect();
        assert_eq!(
            ch_texts,
            vec![
                "existing channel msg",
                "first dup channel msg",
                "second dup channel msg"
            ]
        );
        assert_eq!(ch_msgs[0].id, "m1");

        let dm_conv = format!("c:{bob_key}");
        let dm_msgs: Vec<&FfiMessage> = all.iter().filter(|m| m.conversation == dm_conv).collect();
        assert_eq!(dm_msgs.len(), 1);
        assert_eq!(dm_msgs[0].text, "distinct bob dm with colliding m1 id");
        assert_ne!(dm_msgs[0].id, "m1");
    }

    #[test]
    fn restore_backup_json_preserves_chronological_order_for_older_imported_messages_across_reopen()
    {
        let db_path = crate::store::scratch("session-history-chrono-order");
        let self_key = "22".repeat(32);
        let ch_secret = "11".repeat(16);

        let newer_history = serde_json::json!({
            "format": "ommesh-history",
            "version": 1,
            "radio": { "key": self_key, "name": "MyNode" },
            "channels": [{ "name": "Public", "secret": ch_secret }],
            "contacts": [],
            "messages": [
                {
                    "id": "newer-2000",
                    "chat": { "channel": ch_secret },
                    "direction": "in",
                    "text": "newer message at t=2000",
                    "sentAt": "1970-01-01T00:33:20Z",
                    "receivedAt": "1970-01-01T00:33:20Z",
                    "from": { "name": "Alice" }
                }
            ]
        })
        .to_string();

        let older_history = serde_json::json!({
            "format": "ommesh-history",
            "version": 1,
            "radio": { "key": self_key, "name": "MyNode" },
            "channels": [{ "name": "Public", "secret": ch_secret }],
            "contacts": [],
            "messages": [
                {
                    "id": "older-1000",
                    "chat": { "channel": ch_secret },
                    "direction": "in",
                    "text": "older message at t=1000",
                    "sentAt": "1970-01-01T00:16:40Z",
                    "receivedAt": "1970-01-01T00:16:40Z",
                    "from": { "name": "Alice" }
                }
            ]
        })
        .to_string();

        {
            let s = Session::new(db_path.clone(), "Ommesh".into());
            s.restore_backup_json(newer_history);
            s.restore_backup_json(older_history);
            let msgs: Vec<FfiMessage> = s
                .all_messages_page(0, 10)
                .into_iter()
                .filter(|m| m.conversation == "ch:0")
                .collect();
            assert_eq!(msgs.len(), 2);
            assert_eq!(msgs[0].timestamp, 1000);
            assert_eq!(msgs[1].timestamp, 2000);
        }

        // Reopen SQLite from disk and verify t=1000 appears BEFORE t=2000.
        let s_reopen = Session::new(db_path, "Ommesh".into());
        let msgs: Vec<FfiMessage> = s_reopen
            .all_messages_page(0, 10)
            .into_iter()
            .filter(|m| m.conversation == "ch:0")
            .collect();
        assert_eq!(msgs.len(), 2);
        assert_eq!(msgs[0].timestamp, 1000);
        assert_eq!(msgs[0].text, "older message at t=1000");
        assert_eq!(msgs[1].timestamp, 2000);
        assert_eq!(msgs[1].text, "newer message at t=2000");
    }
}
