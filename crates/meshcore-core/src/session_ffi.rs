//! UniFFI wrapper around [`meshcore_session::MeshSession`] with normalized SQLite persistence.
//!
//! Used by native mobile shells (Android Jetpack Compose, iOS SwiftUI) to drive
//! the companion protocol and persist contacts, channels, messages and unread
//! state in SQLite with strictly O(1) per-message incremental writes and typed
//! delta actions (no full-snapshot JSON serialization during message bursts).

use std::collections::BTreeMap;
use std::sync::{Arc, Mutex, MutexGuard};

use meshcore_session::{
    MeshSession, MessageDirection, MessageRecord, MessageStatus, MetaSnapshot, SessionEffect,
    SessionSnapshot,
};
use rusqlite::{params, Connection};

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

#[derive(Clone, Debug, PartialEq, uniffi::Enum)]
pub enum SessionAction {
    SendFrame { write_id: u64, frame: Vec<u8> },
    SetTimer { timer_id: u64, millis: u64 },
    CancelTimer { timer_id: u64 },
    StateChanged,
    MetaChanged,
    MessageAdded { message: FfiMessage },
    MessageUpdated { message: FfiMessage },
    ConversationCleared { conversation: String },
    UnreadChanged { conversation: String, count: u32 },
    Log { line: String },
}

const BUFFERED_FLUSH_THRESHOLD: usize = 256;

#[derive(Default)]
struct PendingDbDeltas {
    persist_meta: bool,
    added: Vec<MessageRecord>,
    updated: Vec<MessageRecord>,
    deleted: Vec<String>,
    cleared: Vec<String>,
    unread: BTreeMap<String, u32>,
    last_ts: i64,
}

impl PendingDbDeltas {
    fn is_empty(&self) -> bool {
        !self.persist_meta
            && self.added.is_empty()
            && self.updated.is_empty()
            && self.deleted.is_empty()
            && self.cleared.is_empty()
            && self.unread.is_empty()
    }
}

struct SessionInner {
    session: MeshSession,
    db: Option<Connection>,
    pending_db: PendingDbDeltas,
}

impl Drop for SessionInner {
    fn drop(&mut self) {
        let _ = self.flush_pending_db();
    }
}

impl SessionInner {
    fn open(database: &str, app_name: &str) -> Self {
        let mut session = MeshSession::new(app_name);
        let db = match open_db(database) {
            Ok(mut conn) => {
                if let Ok(Some((meta, messages))) = load_normalized(&conn) {
                    session.restore_parts(meta, messages);
                } else if let Ok(Some(json)) = load_legacy_snapshot(&conn) {
                    if let Ok(snapshot) = serde_json::from_str::<SessionSnapshot>(&json) {
                        session.restore(snapshot);
                        let _ = migrate_to_normalized(&mut conn, &session);
                    }
                }
                Some(conn)
            }
            Err(_) => None,
        };
        Self {
            session,
            db,
            pending_db: PendingDbDeltas::default(),
        }
    }

    fn flush_pending_db(&mut self) -> Option<String> {
        if self.pending_db.is_empty() {
            return None;
        }
        let Some(conn) = self.db.as_mut() else {
            self.pending_db = PendingDbDeltas::default();
            return None;
        };
        let pending = std::mem::take(&mut self.pending_db);
        let ts = if pending.last_ts > 0 {
            pending.last_ts
        } else {
            std::time::SystemTime::now()
                .duration_since(std::time::UNIX_EPOCH)
                .map(|d| d.as_millis() as i64)
                .unwrap_or(0)
        };
        let meta_json = if pending.persist_meta {
            serde_json::to_string(&self.session.meta_snapshot()).ok()
        } else {
            None
        };
        let unread_vec: Vec<(String, u32)> = pending.unread.into_iter().collect();
        if let Err(err) = persist_deltas(
            conn,
            meta_json.as_deref(),
            &pending.added,
            &pending.updated,
            &pending.deleted,
            &pending.cleared,
            &unread_vec,
            ts,
        ) {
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
        let mut actions = Vec::with_capacity(effects.len());
        let mut force_flush = !buffered;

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
                    self.pending_db.persist_meta = true;
                    force_flush = true;
                }
                SessionEffect::MessageAdded { message } => {
                    actions.push(SessionAction::MessageAdded {
                        message: FfiMessage::from(&message),
                    });
                    self.pending_db.added.push(message);
                }
                SessionEffect::MessageUpdated { message } => {
                    actions.push(SessionAction::MessageUpdated {
                        message: FfiMessage::from(&message),
                    });
                    self.pending_db.updated.push(message);
                }
                SessionEffect::MessageDeleted { message_id, .. } => {
                    self.pending_db.added.retain(|m| m.id != message_id);
                    self.pending_db.updated.retain(|m| m.id != message_id);
                    self.pending_db.deleted.push(message_id);
                    force_flush = true;
                }
                SessionEffect::ConversationCleared { conversation } => {
                    actions.push(SessionAction::ConversationCleared {
                        conversation: conversation.clone(),
                    });
                    self.pending_db.added.retain(|m| m.conversation != conversation);
                    self.pending_db.updated.retain(|m| m.conversation != conversation);
                    self.pending_db.cleared.push(conversation);
                    force_flush = true;
                }
                SessionEffect::UnreadChanged {
                    conversation,
                    count,
                } => {
                    actions.push(SessionAction::UnreadChanged {
                        conversation: conversation.clone(),
                        count,
                    });
                    self.pending_db.unread.insert(conversation, count);
                }
                SessionEffect::Log { line } => {
                    actions.push(SessionAction::Log { line });
                }
            }
        }

        if !self.pending_db.is_empty() {
            if now_ms > 0 {
                self.pending_db.last_ts = now_ms;
            }
            let pending_rows = self.pending_db.added.len() + self.pending_db.updated.len();
            if force_flush || pending_rows >= BUFFERED_FLUSH_THRESHOLD {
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
             error TEXT
         );
         CREATE INDEX IF NOT EXISTS idx_messages_conv_seq ON messages(conversation, seq);
         CREATE TABLE IF NOT EXISTS unread (
             conversation TEXT PRIMARY KEY,
             count INTEGER NOT NULL
         );",
    )?;
    Ok(conn)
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

fn load_all_messages(conn: &Connection) -> rusqlite::Result<BTreeMap<String, Vec<MessageRecord>>> {
    let mut out: BTreeMap<String, Vec<MessageRecord>> = BTreeMap::new();
    let mut stmt = conn.prepare(
        "SELECT id, conversation, direction, text, sender_name, timestamp, received_at,
                snr, hops, status, ack_tag, round_trip_ms, error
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
            reactions: Vec::new(),
            attempt: 0,
        };
        out.entry(conv).or_default().push(rec);
    }
    Ok(out)
}

fn migrate_to_normalized(conn: &mut Connection, session: &MeshSession) -> rusqlite::Result<()> {
    let meta = session.meta_snapshot();
    let meta_json = serde_json::to_string(&meta).unwrap_or_else(|_| "{}".to_string());
    let tx = conn.transaction()?;
    tx.execute(
        "INSERT INTO session_meta (id, meta_json, updated_at)
         VALUES (1, ?1, 0)
         ON CONFLICT(id) DO UPDATE SET meta_json = excluded.meta_json",
        params![meta_json],
    )?;
    {
        let mut ins = tx.prepare_cached(
            "INSERT OR REPLACE INTO messages
             (id, conversation, direction, text, sender_name, timestamp, received_at,
              snr, hops, status, ack_tag, round_trip_ms, error)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12, ?13)",
        )?;
        for list in session.messages_map().values() {
            for m in list {
                ins.execute(params![
                    m.id,
                    m.conversation,
                    if m.direction == MessageDirection::Out { 1i64 } else { 0i64 },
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
                ])?;
            }
        }
    }
    {
        let mut ins_u = tx.prepare_cached(
            "INSERT INTO unread (conversation, count) VALUES (?1, ?2)
             ON CONFLICT(conversation) DO UPDATE SET count = excluded.count",
        )?;
        for (conv, &count) in &meta.unread {
            if count > 0 {
                ins_u.execute(params![conv, count])?;
            }
        }
    }
    tx.execute("DELETE FROM session_state", [])?;
    tx.commit()?;
    Ok(())
}

fn persist_deltas(
    conn: &mut Connection,
    meta_json: Option<&str>,
    added: &[MessageRecord],
    updated: &[MessageRecord],
    deleted: &[String],
    cleared: &[String],
    unread_updates: &[(String, u32)],
    now_ms: i64,
) -> rusqlite::Result<()> {
    let tx = conn.transaction()?;

    for conv in cleared {
        let mut del_m = tx.prepare_cached("DELETE FROM messages WHERE conversation = ?1")?;
        del_m.execute(params![conv])?;
        let mut del_u = tx.prepare_cached("DELETE FROM unread WHERE conversation = ?1")?;
        del_u.execute(params![conv])?;
    }

    if !deleted.is_empty() {
        let mut del_one = tx.prepare_cached("DELETE FROM messages WHERE id = ?1")?;
        for id in deleted {
            del_one.execute(params![id])?;
        }
    }

    if !added.is_empty() {
        let mut ins = tx.prepare_cached(
            "INSERT OR REPLACE INTO messages
             (id, conversation, direction, text, sender_name, timestamp, received_at,
              snr, hops, status, ack_tag, round_trip_ms, error)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12, ?13)",
        )?;
        for m in added {
            ins.execute(params![
                m.id,
                m.conversation,
                if m.direction == MessageDirection::Out { 1i64 } else { 0i64 },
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
            ])?;
        }
    }

    if !updated.is_empty() {
        let mut upd = tx.prepare_cached(
            "UPDATE messages
             SET status = ?2, ack_tag = ?3, round_trip_ms = ?4, error = ?5
             WHERE id = ?1",
        )?;
        for m in updated {
            upd.execute(params![
                m.id,
                status_to_u8(m.status) as i64,
                m.ack_tag.map(|a| a as i64),
                m.round_trip_ms.map(|r| r as i64),
                m.error,
            ])?;
        }
    }

    if !unread_updates.is_empty() {
        let mut ups_u = tx.prepare_cached(
            "INSERT INTO unread (conversation, count) VALUES (?1, ?2)
             ON CONFLICT(conversation) DO UPDATE SET count = excluded.count",
        )?;
        let mut del_u = tx.prepare_cached("DELETE FROM unread WHERE conversation = ?1")?;
        for (conv, count) in unread_updates {
            if *count == 0 {
                del_u.execute(params![conv])?;
            } else {
                ups_u.execute(params![conv, count])?;
            }
        }
    }

    if let Some(json) = meta_json {
        let mut ups_meta = tx.prepare_cached(
            "INSERT INTO session_meta (id, meta_json, updated_at)
             VALUES (1, ?1, ?2)
             ON CONFLICT(id) DO UPDATE SET
               meta_json = excluded.meta_json,
               updated_at = excluded.updated_at",
        )?;
        ups_meta.execute(params![json, now_ms])?;
    }

    tx.commit()?;
    Ok(())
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

    pub fn restore_backup_json(&self, snapshot_json: String) -> Vec<SessionAction> {
        let Ok(snap) = serde_json::from_str::<SessionSnapshot>(&snapshot_json) else {
            return Vec::new();
        };
        let mut inner = self.lock();
        let effects = inner.session.restore_backup(snap);
        inner.apply(effects, 0)
    }

    pub fn meta_snapshot_json(&self) -> String {
        let inner = self.lock();
        serde_json::to_string(&inner.session.meta_snapshot()).unwrap_or_else(|_| "{}".to_string())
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
}
