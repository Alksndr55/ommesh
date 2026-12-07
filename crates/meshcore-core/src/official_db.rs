//! Official MeshCore app SQLite `.db` history reader matched 1-to-1 with
//! `apps/web/src/lib/history/meshcoreApp.ts`.

use std::collections::{HashMap, HashSet};

use meshcore_domain::history::{
    format_iso_utc, ContactKind, ContactOn, HistoryBody, HistoryChannel, HistoryChat,
    HistoryContact, HistoryDirection, HistoryEcho, HistoryFrom, HistoryMessage,
    HistoryMessageStatus,
};
use meshcore_domain::routing::contact_route;
use meshcore_protocol::bytes::to_hex;
use meshcore_protocol::codes::{PUB_KEY_PREFIX_SIZE, TXT_TYPE_CLI_DATA};
use rusqlite::{types::ValueRef, Connection, OpenFlags, Row};

pub struct MeshCoreAppHistory {
    pub radio_key: Option<String>,
    pub body: HistoryBody,
    pub console_skipped: usize,
}

const NEEDED_TABLES: [&str; 4] = [
    "channels",
    "channel_messages",
    "contacts",
    "contact_messages",
];

fn has_table(conn: &Connection, name: &str) -> bool {
    conn.query_row(
        "SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = ?1 LIMIT 1",
        [name],
        |_| Ok(()),
    )
    .is_ok()
}

fn col_index_map(stmt: &rusqlite::Statement<'_>) -> HashMap<String, usize> {
    stmt.column_names()
        .enumerate()
        .map(|(i, n)| (n.to_string(), i))
        .collect()
}

fn val_is_null(row: &Row<'_>, cols: &HashMap<String, usize>, name: &str) -> bool {
    match cols.get(name) {
        Some(&idx) => matches!(row.get_ref(idx), Ok(ValueRef::Null) | Err(_)),
        None => true,
    }
}

fn val_str(row: &Row<'_>, cols: &HashMap<String, usize>, name: &str) -> String {
    let Some(&idx) = cols.get(name) else {
        return String::new();
    };
    match row.get_ref(idx) {
        Ok(ValueRef::Text(b)) => String::from_utf8_lossy(b).into_owned(),
        Ok(ValueRef::Blob(b)) => String::from_utf8_lossy(b).into_owned(),
        Ok(ValueRef::Integer(i)) => i.to_string(),
        Ok(ValueRef::Real(f)) => f.to_string(),
        _ => String::new(),
    }
}

fn val_i64(row: &Row<'_>, cols: &HashMap<String, usize>, name: &str) -> i64 {
    let Some(&idx) = cols.get(name) else {
        return 0;
    };
    match row.get_ref(idx) {
        Ok(ValueRef::Integer(i)) => i,
        Ok(ValueRef::Real(f)) => f as i64,
        Ok(ValueRef::Text(b)) => std::str::from_utf8(b)
            .ok()
            .and_then(|s| s.trim().parse::<i64>().ok())
            .unwrap_or(0),
        _ => 0,
    }
}

fn val_f64_opt(row: &Row<'_>, cols: &HashMap<String, usize>, name: &str) -> Option<f64> {
    let &idx = cols.get(name)?;
    match row.get_ref(idx) {
        Ok(ValueRef::Real(f)) => Some(f),
        Ok(ValueRef::Integer(i)) => Some(i as f64),
        Ok(ValueRef::Text(b)) => std::str::from_utf8(b).ok()?.trim().parse::<f64>().ok(),
        _ => None,
    }
}

fn val_blob(row: &Row<'_>, cols: &HashMap<String, usize>, name: &str) -> Vec<u8> {
    let Some(&idx) = cols.get(name) else {
        return Vec::new();
    };
    match row.get_ref(idx) {
        Ok(ValueRef::Blob(b)) => b.to_vec(),
        _ => Vec::new(),
    }
}

fn val_hex(row: &Row<'_>, cols: &HashMap<String, usize>, name: &str) -> Option<String> {
    let &idx = cols.get(name)?;
    match row.get_ref(idx) {
        Ok(ValueRef::Blob(b)) => Some(to_hex(b)),
        Ok(ValueRef::Text(b)) => {
            let s = std::str::from_utf8(b).ok()?.trim();
            if !s.is_empty() && s.bytes().all(|c| c.is_ascii_hexdigit()) {
                Some(s.to_ascii_lowercase())
            } else {
                None
            }
        }
        _ => None,
    }
}

fn hops_of(row: &Row<'_>, cols: &HashMap<String, usize>) -> Option<u8> {
    if val_is_null(row, cols, "path_len") {
        return None;
    }
    let path_len = (val_i64(row, cols, "path_len") & 0xff) as u8;
    if path_len == 0xff {
        None
    } else {
        Some(path_len & 63)
    }
}

fn split_channel_text(raw: &str) -> (Option<String>, String) {
    match raw.split_once(": ") {
        Some((sender, body)) if !sender.is_empty() => (Some(sender.to_string()), body.to_string()),
        _ => (None, raw.to_string()),
    }
}

fn contact_from_row(row: &Row<'_>, cols: &HashMap<String, usize>, on: ContactOn) -> HistoryContact {
    let key = val_hex(row, cols, "public_key").unwrap_or_default();
    let out_path_len = (val_i64(row, cols, "out_path_len") & 0xff) as i32;
    let custom = val_str(row, cols, "custom_name");
    let adv_name = val_str(row, cols, "adv_name");
    let name = if !custom.is_empty() { custom } else { adv_name };
    let kind = ContactKind::from_adv_type((val_i64(row, cols, "type") & 0xff) as u8);
    let flags_val = (val_i64(row, cols, "flags") & 0xff) as u8;
    let lat = (val_i64(row, cols, "adv_lat") as f64) / 1e6;
    let lon = (val_i64(row, cols, "adv_lon") as f64) / 1e6;
    let last_advert_sec = val_i64(row, cols, "last_advert");
    let last_advert = if last_advert_sec > 0 {
        Some(format_iso_utc(last_advert_sec * 1000))
    } else {
        None
    };
    let out_path_hex = val_hex(row, cols, "out_path").unwrap_or_default();
    let route = if out_path_len == 0xff {
        Some(None)
    } else {
        Some(Some(
            contact_route(out_path_len, &out_path_hex).unwrap_or_default(),
        ))
    };
    HistoryContact {
        key,
        name: Some(name),
        kind: Some(kind),
        on: Some(on),
        removed_by: None,
        flags: if flags_val != 0 {
            Some(flags_val)
        } else {
            None
        },
        lat: if lat != 0.0 || lon != 0.0 {
            Some(lat)
        } else {
            None
        },
        lon: if lat != 0.0 || lon != 0.0 {
            Some(lon)
        } else {
            None
        },
        last_advert,
        last_heard: None,
        route,
    }
}

pub fn read_meshcore_app_db(db_path: &str) -> Result<MeshCoreAppHistory, String> {
    let conn = Connection::open_with_flags(db_path, OpenFlags::SQLITE_OPEN_READ_ONLY)
        .map_err(|e| format!("cannot open SQLite database: {e}"))?;
    read_meshcore_app_conn(&conn)
}

pub fn read_meshcore_app_conn(conn: &Connection) -> Result<MeshCoreAppHistory, String> {
    for table in NEEDED_TABLES {
        if !has_table(conn, table) {
            return Err(format!(
                "not an official MeshCore app export: no {table} table"
            ));
        }
    }

    // 1. Contacts & discovered contacts
    let mut contacts: Vec<HistoryContact> = Vec::new();
    let mut known: HashMap<String, HistoryContact> = HashMap::new();
    {
        let mut stmt = conn
            .prepare("SELECT * FROM contacts")
            .map_err(|e| format!("contacts query failed: {e}"))?;
        let cols = col_index_map(&stmt);
        let mut rows = stmt
            .query([])
            .map_err(|e| format!("contacts read failed: {e}"))?;
        while let Ok(Some(row)) = rows.next() {
            let c = contact_from_row(row, &cols, ContactOn::Radio);
            if c.key.len() == 64 {
                known.insert(c.key.clone(), c.clone());
                contacts.push(c);
            }
        }
    }
    let mut heard: Vec<HistoryContact> = Vec::new();
    if has_table(conn, "discovered_contacts") {
        if let Ok(mut stmt) = conn.prepare("SELECT * FROM discovered_contacts") {
            let cols = col_index_map(&stmt);
            if let Ok(mut rows) = stmt.query([]) {
                while let Ok(Some(row)) = rows.next() {
                    let mut c = contact_from_row(row, &cols, ContactOn::Heard);
                    if c.key.len() == 64 && !known.contains_key(&c.key) {
                        if c.last_advert.is_some() {
                            c.last_heard = c.last_advert.clone();
                        }
                        heard.push(c);
                    }
                }
            }
        }
    }
    let mut everyone = contacts;
    everyone.extend(heard);

    // 2. Channels
    let mut channels: Vec<HistoryChannel> = Vec::new();
    {
        let mut stmt = conn
            .prepare("SELECT * FROM channels")
            .map_err(|e| format!("channels query failed: {e}"))?;
        let cols = col_index_map(&stmt);
        let mut rows = stmt
            .query([])
            .map_err(|e| format!("channels read failed: {e}"))?;
        while let Ok(Some(row)) = rows.next() {
            if let Some(secret) = val_hex(row, &cols, "secret") {
                if secret.len() == 32 && !secret.bytes().all(|b| b == b'0') {
                    channels.push(HistoryChannel {
                        secret,
                        name: val_str(row, &cols, "name"),
                    });
                }
            }
        }
    }

    // 3. Outgoing channel message echoes
    let mut echoes_by_msg: HashMap<i64, Vec<HistoryEcho>> = HashMap::new();
    if has_table(conn, "channel_message_heard_repeats") {
        let mut ours: HashSet<i64> = HashSet::new();
        if let Ok(mut stmt) = conn.prepare("SELECT id, \"from\" FROM channel_messages") {
            let cols = col_index_map(&stmt);
            if let Ok(mut rows) = stmt.query([]) {
                while let Ok(Some(row)) = rows.next() {
                    if !val_is_null(row, &cols, "from") {
                        ours.insert(val_i64(row, &cols, "id"));
                    }
                }
            }
        }
        if let Ok(mut stmt) = conn.prepare("SELECT * FROM channel_message_heard_repeats") {
            let cols = col_index_map(&stmt);
            if let Ok(mut rows) = stmt.query([]) {
                while let Ok(Some(row)) = rows.next() {
                    let mid = val_i64(row, &cols, "channel_message_id");
                    if !ours.contains(&mid) {
                        continue;
                    }
                    let path_bytes = val_blob(row, &cols, "path");
                    let path_len = if val_is_null(row, &cols, "path_len") {
                        path_bytes.len() as i32
                    } else {
                        (val_i64(row, &cols, "path_len") & 0xff) as i32
                    };
                    let path = contact_route(path_len, &to_hex(&path_bytes)).unwrap_or_default();
                    let snr = val_f64_opt(row, &cols, "snr").unwrap_or(0.0);
                    let list = echoes_by_msg.entry(mid).or_default();
                    let dedup = path.join(",");
                    if !list.iter().any(|e| e.path.join(",") == dedup) {
                        list.push(HistoryEcho { path, snr });
                    }
                }
            }
        }
    }

    let mut radio_keys: HashSet<String> = HashSet::new();
    let mut messages: Vec<HistoryMessage> = Vec::new();

    // 4. Channel messages
    {
        let mut stmt = conn
            .prepare("SELECT * FROM channel_messages")
            .map_err(|e| format!("channel_messages query failed: {e}"))?;
        let cols = col_index_map(&stmt);
        let mut rows = stmt
            .query([])
            .map_err(|e| format!("channel_messages read failed: {e}"))?;
        while let Ok(Some(row)) = rows.next() {
            let from_null = val_is_null(row, &cols, "from");
            let is_out = !from_null;
            if is_out {
                let from_key = val_str(row, &cols, "from").to_ascii_lowercase();
                if !from_key.is_empty() {
                    radio_keys.insert(from_key);
                }
            }
            let Some(secret) = val_hex(row, &cols, "channel_secret") else {
                continue;
            };
            if secret.len() != 32 {
                continue;
            }
            let row_id = val_i64(row, &cols, "id");
            let sent_at = format_iso_utc(val_i64(row, &cols, "sender_timestamp") * 1000);
            let received_at = Some(format_iso_utc(val_i64(row, &cols, "timestamp")));
            let snr = val_f64_opt(row, &cols, "snr");
            let hops = hops_of(row, &cols);
            let raw_text = val_str(row, &cols, "text");

            if is_out {
                let copies = echoes_by_msg.remove(&row_id).unwrap_or_default();
                let repeats_heard = val_i64(row, &cols, "repeats_heard_count");
                let status = if !copies.is_empty() || repeats_heard > 0 {
                    HistoryMessageStatus::Sent
                } else {
                    HistoryMessageStatus::Unheard
                };
                messages.push(HistoryMessage {
                    id: Some(format!("official:ch:{row_id}")),
                    chat: HistoryChat::Channel { channel: secret },
                    direction: HistoryDirection::Out,
                    text: raw_text,
                    sent_at,
                    received_at,
                    from: None,
                    room_post: None,
                    snr,
                    hops,
                    status: Some(status),
                    round_trip_ms: None,
                    error: None,
                    route: None,
                    echoes: if copies.is_empty() { None } else { Some(copies) },
                });
            } else {
                let (sender, body) = split_channel_text(&raw_text);
                messages.push(HistoryMessage {
                    id: Some(format!("official:ch:{row_id}")),
                    chat: HistoryChat::Channel { channel: secret },
                    direction: HistoryDirection::In,
                    text: body,
                    sent_at,
                    received_at,
                    from: sender.map(|name| HistoryFrom {
                        name: Some(name),
                        key: None,
                    }),
                    room_post: None,
                    snr,
                    hops,
                    status: None,
                    round_trip_ms: None,
                    error: None,
                    route: None,
                    echoes: None,
                });
            }
        }
    }

    // 5. Direct / Room messages (skipping repeater console CliData)
    let mut console_skipped = 0usize;
    {
        let mut stmt = conn
            .prepare("SELECT * FROM contact_messages")
            .map_err(|e| format!("contact_messages query failed: {e}"))?;
        let cols = col_index_map(&stmt);
        let mut rows = stmt
            .query([])
            .map_err(|e| format!("contact_messages read failed: {e}"))?;
        while let Ok(Some(row)) = rows.next() {
            if val_i64(row, &cols, "txt_type") == i64::from(TXT_TYPE_CLI_DATA) {
                console_skipped += 1;
                continue;
            }
            let status_str = val_str(row, &cols, "status");
            let is_out = status_str != "received";
            let from_key = val_str(row, &cols, "from").to_ascii_lowercase();
            let to_key = val_str(row, &cols, "to").to_ascii_lowercase();
            let own_key = if is_out { &from_key } else { &to_key };
            if !own_key.is_empty() {
                radio_keys.insert(own_key.clone());
            }
            let peer = if is_out { to_key } else { from_key };
            if peer.len() != 64 {
                continue;
            }
            let row_id = val_i64(row, &cols, "id");
            let sent_at = format_iso_utc(val_i64(row, &cols, "sender_timestamp") * 1000);
            let received_at = Some(format_iso_utc(val_i64(row, &cols, "timestamp")));
            let snr = val_f64_opt(row, &cols, "snr");
            let hops = hops_of(row, &cols);
            let text = val_str(row, &cols, "text");

            if is_out {
                let status = match status_str.as_str() {
                    "delivered" => HistoryMessageStatus::Delivered,
                    "failed" => HistoryMessageStatus::Failed,
                    "sending" => HistoryMessageStatus::Sending,
                    _ => HistoryMessageStatus::Unconfirmed,
                };
                let rtt = if val_is_null(row, &cols, "rtt") {
                    None
                } else {
                    Some(val_i64(row, &cols, "rtt").max(0) as u64)
                };
                let error = if val_is_null(row, &cols, "error") {
                    None
                } else {
                    let e = val_str(row, &cols, "error");
                    if e.is_empty() { None } else { Some(e) }
                };
                messages.push(HistoryMessage {
                    id: Some(format!("official:dm:{row_id}")),
                    chat: HistoryChat::Contact { contact: peer },
                    direction: HistoryDirection::Out,
                    text,
                    sent_at,
                    received_at,
                    from: None,
                    room_post: None,
                    snr,
                    hops,
                    status: Some(status),
                    round_trip_ms: rtt,
                    error,
                    route: None,
                    echoes: None,
                });
            } else {
                let author = if val_is_null(row, &cols, "room_post_author_pub_key_prefix") {
                    None
                } else {
                    let a = val_str(row, &cols, "room_post_author_pub_key_prefix")
                        .trim()
                        .to_ascii_lowercase();
                    if a.is_empty() { None } else { Some(a) }
                };
                let key = author
                    .clone()
                    .unwrap_or_else(|| peer.chars().take(PUB_KEY_PREFIX_SIZE * 2).collect());
                let name = if let Some(ref auth) = author {
                    everyone
                        .iter()
                        .find(|c| c.key.starts_with(auth))
                        .and_then(|c| c.name.clone())
                        .filter(|n| !n.is_empty())
                } else {
                    known
                        .get(&peer)
                        .and_then(|c| c.name.clone())
                        .filter(|n| !n.is_empty())
                };
                messages.push(HistoryMessage {
                    id: Some(format!("official:dm:{row_id}")),
                    chat: HistoryChat::Contact { contact: peer },
                    direction: HistoryDirection::In,
                    text,
                    sent_at,
                    received_at,
                    from: Some(HistoryFrom {
                        name,
                        key: Some(key),
                    }),
                    room_post: if author.is_some() { Some(true) } else { None },
                    snr,
                    hops,
                    status: None,
                    round_trip_ms: None,
                    error: None,
                    route: None,
                    echoes: None,
                });
            }
        }
    }

    let radio_key = if radio_keys.len() == 1 {
        radio_keys.into_iter().next()
    } else {
        None
    };

    Ok(MeshCoreAppHistory {
        radio_key,
        body: HistoryBody {
            channels,
            contacts: everyone,
            messages,
        },
        console_skipped,
    })
}
