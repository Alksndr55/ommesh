//! UniFFI wrapper around [`meshcore_session::MeshSession`] with SQLite persistence.
//!
//! Used by native mobile shells (Android Jetpack Compose, iOS SwiftUI) to drive
//! the companion protocol and persist contacts, channels, messages and unread
//! state in a single SQLite database on device.

use std::sync::{Arc, Mutex, MutexGuard};

use meshcore_session::{MeshSession, SessionEffect, SessionSnapshot};
use rusqlite::{params, Connection};

#[derive(Clone, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum SessionAction {
    SendFrame { write_id: u64, frame: Vec<u8> },
    SetTimer { timer_id: u64, millis: u64 },
    CancelTimer { timer_id: u64 },
    StateChanged,
    Log { line: String },
}

struct SessionInner {
    session: MeshSession,
    db: Option<Connection>,
}

impl SessionInner {
    fn open(database: &str, app_name: &str) -> Self {
        let mut session = MeshSession::new(app_name);
        let db = match open_db(database) {
            Ok(conn) => {
                if let Ok(Some(json)) = load_snapshot(&conn) {
                    if let Ok(snapshot) = serde_json::from_str::<SessionSnapshot>(&json) {
                        session.restore(snapshot);
                    }
                }
                Some(conn)
            }
            Err(_) => None,
        };
        Self { session, db }
    }

    fn apply(&mut self, effects: Vec<SessionEffect>, now_ms: i64) -> Vec<SessionAction> {
        let mut actions = Vec::with_capacity(effects.len());
        let mut persist = false;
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
                SessionEffect::PersistRequired => {
                    persist = true;
                }
                SessionEffect::Log { line } => {
                    actions.push(SessionAction::Log { line });
                }
            }
        }
        if persist {
            if let Some(conn) = self.db.as_ref() {
                if let Ok(json) = serde_json::to_string(&self.session.snapshot()) {
                    let ts = if now_ms > 0 {
                        now_ms
                    } else {
                        std::time::SystemTime::now()
                            .duration_since(std::time::UNIX_EPOCH)
                            .map(|d| d.as_millis() as i64)
                            .unwrap_or(0)
                    };
                    if let Err(err) = save_snapshot(conn, &json, ts) {
                        actions.push(SessionAction::Log {
                            line: format!("session db save failed: {err}"),
                        });
                    }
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
         CREATE TABLE IF NOT EXISTS session_state (
             id INTEGER PRIMARY KEY CHECK (id = 1),
             snapshot_json TEXT NOT NULL,
             updated_at INTEGER NOT NULL
         );",
    )?;
    Ok(conn)
}

fn load_snapshot(conn: &Connection) -> rusqlite::Result<Option<String>> {
    let mut stmt = conn.prepare("SELECT snapshot_json FROM session_state WHERE id = 1")?;
    let mut rows = stmt.query([])?;
    if let Some(row) = rows.next()? {
        Ok(Some(row.get(0)?))
    } else {
        Ok(None)
    }
}

fn save_snapshot(conn: &Connection, json: &str, now_ms: i64) -> rusqlite::Result<()> {
    conn.execute(
        "INSERT INTO session_state (id, snapshot_json, updated_at)
         VALUES (1, ?1, ?2)
         ON CONFLICT(id) DO UPDATE SET
           snapshot_json = excluded.snapshot_json,
           updated_at = excluded.updated_at",
        params![json, now_ms],
    )?;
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

    pub fn write_done(
        &self,
        write_id: u64,
        ok: bool,
        error: Option<String>,
        now_ms: i64,
    ) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects = inner.session.on_write_done(write_id, ok, error, now_ms);
        inner.apply(effects, now_ms)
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

    pub fn clear_console(&self, public_key_hex: String) -> Vec<SessionAction> {
        let mut inner = self.lock();
        let effects = inner.session.clear_console(&public_key_hex);
        inner.apply(effects, 0)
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

    #[test]
    fn session_persists_snapshot_to_sqlite_across_restarts() {
        let path = crate::store::scratch("session-sqlite");
        let now = 1_730_000_500_000;

        {
            let s = Session::new(path.clone(), "Ommesh".into());
            let actions = s.connect(now);
            let write_id = actions
                .iter()
                .find_map(|a| match a {
                    SessionAction::SendFrame { write_id, .. } => Some(*write_id),
                    _ => None,
                })
                .unwrap();
            s.write_done(write_id, true, None, now);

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
                .string("PersistedNode");
            s.from_radio(w.into_bytes(), now + 10);
        }

        // Reopen from disk
        let s2 = Session::new(path, "Ommesh".into());
        let snap: SessionSnapshot = serde_json::from_str(&s2.snapshot_json()).unwrap();
        assert_eq!(snap.self_info.as_ref().unwrap().name, "PersistedNode");
    }
}
