//! Full radio backup (`ommesh-backup` v1) writer, strict parser/validator,
//! and selective restore planner matched 1-to-1 with `apps/web/src/lib/backup/{format,plan}.ts`.

use std::collections::{BTreeMap, BTreeSet, HashMap, HashSet};
use std::fmt;

use meshcore_protocol::bytes::from_hex;
use meshcore_protocol::codes::CONTACT_FLAG_FAVOURITE;
use meshcore_protocol::identity::{private_key_fault, public_key_of};
use serde::{Deserialize, Serialize};
use serde_json::{Map, Value};

use crate::history::{
    contact_record, format_iso_utc, history_file_name, parse_iso_rfc3339_ms, read_history,
    write_history, ContactInput, ContactOn, HistoryChat, HistoryErrorKind, HistoryFile,
    ImportedContact, WriteHistoryInput,
};

pub const BACKUP_FORMAT: &str = "ommesh-backup";
pub const BACKUP_VERSION: u32 = 1;

pub const RESTORE_PARTS: [&str; 6] = ["key", "settings", "channels", "contacts", "chats", "app"];

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub enum BackupErrorKind {
    NotBackup,
    Newer,
    Field,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct BackupFileError {
    pub kind: BackupErrorKind,
    pub path: String,
    pub message: String,
}

impl BackupFileError {
    pub fn not_backup() -> Self {
        Self {
            kind: BackupErrorKind::NotBackup,
            path: String::new(),
            message: "not a copy of a radio".to_string(),
        }
    }

    pub fn newer() -> Self {
        Self {
            kind: BackupErrorKind::Newer,
            path: String::new(),
            message: "the copy is of a newer version".to_string(),
        }
    }

    pub fn field(path: impl Into<String>) -> Self {
        let path = path.into();
        let message = format!("the copy is wrong at {path}");
        Self {
            kind: BackupErrorKind::Field,
            path,
            message,
        }
    }
}

impl fmt::Display for BackupFileError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.write_str(&self.message)
    }
}

impl std::error::Error for BackupFileError {}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct BackupChannel {
    pub slot: u8,
    pub name: String,
    pub secret: String,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct BackupKey {
    pub name: String,
    pub public_key: String,
    pub private_key: String,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct BackupRadioParams {
    pub frequency_khz: u32,
    pub bandwidth_hz: u32,
    pub spreading_factor: u8,
    pub coding_rate: u8,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub repeat: Option<bool>,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct BackupLocation {
    pub lat: f64,
    pub lon: f64,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct BackupOtherParams {
    pub manual_add_contacts: u8,
    pub telemetry_mode_base: u8,
    pub telemetry_mode_location: u8,
    pub telemetry_mode_environment: u8,
    pub advert_loc_policy: u8,
    pub multi_acks: u8,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct BackupTuning {
    pub rx_delay_base: f64,
    pub airtime_factor: f64,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct BackupAutoAdd {
    pub config: u8,
    pub max_hops: u8,
}

#[derive(Clone, Debug, Default, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct BackupRadioSettings {
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub radio: Option<BackupRadioParams>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub tx_power: Option<i8>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub location: Option<BackupLocation>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub other: Option<BackupOtherParams>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub tuning: Option<BackupTuning>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub auto_add: Option<BackupAutoAdd>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub path_hash_mode: Option<u8>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub region: Option<Option<String>>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub ble_pin: Option<u32>,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct BackupRadioSection {
    pub name: String,
    pub public_key: String,
    pub settings: BackupRadioSettings,
    pub channels: Vec<BackupChannel>,
}

#[derive(Clone, Debug, Default, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct BackupApp {
    #[serde(default)]
    pub settings: Map<String, Value>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub routing: Option<Value>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub channel_regions: Option<BTreeMap<String, String>>,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct BackupFile {
    pub format: String,
    pub version: u32,
    pub saved: String,
    pub by: String,
    pub key: Option<BackupKey>,
    pub radio: BackupRadioSection,
    pub history: HistoryFile,
    pub app: BackupApp,
}

pub fn backup_file_name(radio_name: &str, now_ms: i64, tz_offset_min: i32) -> String {
    let base = history_file_name(radio_name, now_ms, tz_offset_min);
    if let Some(rest) = base.strip_prefix("ommesh-") {
        format!("ommesh-backup-{rest}")
    } else {
        format!("ommesh-backup-{base}")
    }
}

pub struct WriteBackupInput {
    pub history_input: WriteHistoryInput,
    pub private_key_hex: Option<String>,
    pub radio_settings: BackupRadioSettings,
    pub app_settings: Map<String, Value>,
    pub routing_json: Option<Value>,
    pub channel_regions: BTreeMap<String, String>,
}

pub fn write_backup(input: WriteBackupInput) -> Result<BackupFile, BackupFileError> {
    let self_info = input
        .history_input
        .self_info
        .as_ref()
        .ok_or_else(BackupFileError::not_backup)?;
    let radio_name = self_info.name.clone();
    let public_key = self_info.key.to_ascii_lowercase();
    let by = input.history_input.app.clone();
    let now_ms = input.history_input.now_ms;
    let channels: Vec<BackupChannel> = input
        .history_input
        .channels
        .iter()
        .filter(|c| c.secret.len() == 32)
        .map(|c| BackupChannel {
            slot: c.index,
            name: c.name.clone(),
            secret: c.secret.to_ascii_lowercase(),
        })
        .collect();
    let history = write_history(&input.history_input).map_err(|_| BackupFileError::not_backup())?;
    let key = input
        .private_key_hex
        .map(|pk| pk.trim().to_ascii_lowercase())
        .filter(|pk| pk.len() == 128 && pk.bytes().all(|b| b.is_ascii_hexdigit()))
        .map(|private_key| BackupKey {
            name: radio_name.clone(),
            public_key: public_key.clone(),
            private_key,
        });
    Ok(BackupFile {
        format: BACKUP_FORMAT.to_string(),
        version: BACKUP_VERSION,
        saved: format_iso_utc(now_ms),
        by,
        key,
        radio: BackupRadioSection {
            name: radio_name,
            public_key,
            settings: input.radio_settings,
            channels,
        },
        history,
        app: BackupApp {
            settings: input.app_settings,
            routing: input.routing_json,
            channel_regions: Some(input.channel_regions),
        },
    })
}

pub fn parse_backup(raw_json: &str) -> Result<BackupFile, BackupFileError> {
    let val: Value = serde_json::from_str(raw_json).map_err(|_| BackupFileError::not_backup())?;
    let obj = val.as_object().ok_or_else(BackupFileError::not_backup)?;
    if obj.get("format").and_then(Value::as_str) != Some(BACKUP_FORMAT) {
        return Err(BackupFileError::not_backup());
    }
    let version = obj
        .get("version")
        .and_then(Value::as_u64)
        .filter(|&v| v >= 1)
        .ok_or_else(|| BackupFileError::field("version"))? as u32;
    if version > BACKUP_VERSION {
        return Err(BackupFileError::newer());
    }
    let radio_obj = obj
        .get("radio")
        .and_then(Value::as_object)
        .ok_or_else(|| BackupFileError::field("radio"))?;
    let public_key = check_hex(radio_obj.get("publicKey"), "radio.publicKey", 64)?;
    let saved = obj
        .get("saved")
        .and_then(Value::as_str)
        .filter(|s| parse_iso_rfc3339_ms(s).is_some())
        .ok_or_else(|| BackupFileError::field("saved"))?
        .to_string();
    let by = obj
        .get("by")
        .and_then(Value::as_str)
        .ok_or_else(|| BackupFileError::field("by"))?
        .to_string();

    let history_val = obj
        .get("history")
        .ok_or_else(|| BackupFileError::field("history"))?;
    let history = read_history(history_val).map_err(|err| match err.kind {
        HistoryErrorKind::Newer => BackupFileError::newer(),
        HistoryErrorKind::Field => BackupFileError::field(format!("history.{}", err.path)),
        HistoryErrorKind::NotHistory => BackupFileError::field("history"),
    })?;
    if history.radio.key != public_key {
        return Err(BackupFileError::field("history.radio.key"));
    }

    let key = match obj.get("key") {
        None | Some(Value::Null) => None,
        Some(v) => {
            let ko = v
                .as_object()
                .ok_or_else(|| BackupFileError::field("key"))?;
            let priv_hex = check_hex(ko.get("privateKey"), "key.privateKey", 128)?;
            let priv_bytes =
                from_hex(&priv_hex).map_err(|_| BackupFileError::field("key.privateKey"))?;
            if private_key_fault(&priv_bytes).is_some() {
                return Err(BackupFileError::field("key.privateKey"));
            }
            let derived = public_key_of(&priv_bytes)
                .map_err(|_| BackupFileError::field("key.privateKey"))?;
            let derived_hex = meshcore_protocol::bytes::to_hex(&derived);
            if derived_hex != public_key {
                return Err(BackupFileError::field("key.privateKey"));
            }
            let kname = ko
                .get("name")
                .and_then(Value::as_str)
                .ok_or_else(|| BackupFileError::field("key.name"))?
                .to_string();
            Some(BackupKey {
                name: kname,
                public_key: public_key.clone(),
                private_key: priv_hex,
            })
        }
    };

    let radio_name = radio_obj
        .get("name")
        .and_then(Value::as_str)
        .ok_or_else(|| BackupFileError::field("radio.name"))?
        .to_string();
    let settings_val = radio_obj
        .get("settings")
        .ok_or_else(|| BackupFileError::field("radio.settings"))?;
    if !settings_val.is_object() {
        return Err(BackupFileError::field("radio.settings"));
    }
    let settings: BackupRadioSettings = serde_json::from_value(settings_val.clone())
        .map_err(|_| BackupFileError::field("radio.settings"))?;

    let channels_arr = radio_obj
        .get("channels")
        .and_then(Value::as_array)
        .ok_or_else(|| BackupFileError::field("radio.channels"))?;
    let mut channels = Vec::with_capacity(channels_arr.len());
    for (idx, item) in channels_arr.iter().enumerate() {
        let co = item
            .as_object()
            .ok_or_else(|| BackupFileError::field(format!("radio.channels[{idx}]")))?;
        let slot = co
            .get("slot")
            .and_then(Value::as_u64)
            .filter(|&s| s <= 255)
            .ok_or_else(|| BackupFileError::field(format!("radio.channels[{idx}].slot")))?
            as u8;
        let name = co
            .get("name")
            .and_then(Value::as_str)
            .ok_or_else(|| BackupFileError::field(format!("radio.channels[{idx}].name")))?
            .to_string();
        let secret = check_hex(
            co.get("secret"),
            &format!("radio.channels[{idx}].secret"),
            32,
        )?;
        channels.push(BackupChannel { slot, name, secret });
    }

    let app = match obj.get("app") {
        None => BackupApp::default(),
        Some(v) => {
            let ao = v
                .as_object()
                .ok_or_else(|| BackupFileError::field("app"))?;
            let app_settings = match ao.get("settings") {
                None => Map::new(),
                Some(sv) => sv
                    .as_object()
                    .ok_or_else(|| BackupFileError::field("app.settings"))?
                    .clone(),
            };
            let routing = ao.get("routing").cloned();
            let channel_regions = match ao.get("channelRegions") {
                None => None,
                Some(rv) => {
                    let ro = rv
                        .as_object()
                        .ok_or_else(|| BackupFileError::field("app.channelRegions"))?;
                    let mut map = BTreeMap::new();
                    for (k, v) in ro {
                        let s = v
                            .as_str()
                            .ok_or_else(|| BackupFileError::field(format!("app.channelRegions.{k}")))?;
                        map.insert(k.clone(), s.to_string());
                    }
                    Some(map)
                }
            };
            BackupApp {
                settings: app_settings,
                routing,
                channel_regions,
            }
        }
    };

    Ok(BackupFile {
        format: BACKUP_FORMAT.to_string(),
        version,
        saved,
        by,
        key,
        radio: BackupRadioSection {
            name: radio_name,
            public_key,
            settings,
            channels,
        },
        history,
        app,
    })
}

fn check_hex(val: Option<&Value>, path: &str, len: usize) -> Result<String, BackupFileError> {
    let s = val
        .and_then(Value::as_str)
        .ok_or_else(|| BackupFileError::field(path))?
        .to_ascii_lowercase();
    if s.len() == len && s.bytes().all(|b| b.is_ascii_hexdigit()) {
        Ok(s)
    } else {
        Err(BackupFileError::field(path))
    }
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RestorePlanSummary {
    pub saved_ms: i64,
    pub same_radio: bool,
    pub radio_name: String,
    pub radio_key: String,
    pub has_private_key: bool,
    pub contacts_to_add: usize,
    pub room: Option<usize>,
    pub overflow: usize,
    pub channels_to_add: usize,
    pub total_channels: usize,
    pub messages: usize,
    pub chats: usize,
    pub available_parts: Vec<String>,
}

pub struct RestoreTargetInfo<'a> {
    pub self_key: &'a str,
    pub max_contacts: Option<usize>,
    pub existing_contacts: &'a [ContactInput],
    pub existing_channel_secrets: &'a [String],
    pub now_ms: i64,
}

pub fn plan_restore(file: &BackupFile, target: &RestoreTargetInfo<'_>) -> (RestorePlanSummary, Vec<ImportedContact>) {
    let mut written: HashMap<String, usize> = HashMap::new();
    let mut chat_set: HashSet<String> = HashSet::new();
    for m in &file.history.messages {
        match &m.chat {
            HistoryChat::Contact { contact } => {
                let k = contact.to_ascii_lowercase();
                *written.entry(k.clone()).or_insert(0) += 1;
                chat_set.insert(format!("c:{k}"));
            }
            HistoryChat::Channel { channel } => {
                chat_set.insert(format!("ch:{}", channel.to_ascii_lowercase()));
            }
            HistoryChat::Prefix { prefix } => {
                chat_set.insert(format!("p:{}", prefix.to_ascii_lowercase()));
            }
        }
    }

    let existing_saved: HashSet<String> = target
        .existing_contacts
        .iter()
        .filter(|c| !c.unsaved)
        .map(|c| c.key.to_ascii_lowercase())
        .collect();

    let mut contacts: Vec<ImportedContact> = file
        .history
        .contacts
        .iter()
        .filter(|c| c.on.unwrap_or(ContactOn::Radio) == ContactOn::Radio)
        .map(|c| contact_record(c, target.now_ms))
        .filter(|c| !existing_saved.contains(&c.key.to_ascii_lowercase()))
        .collect();

    contacts.sort_by(|a, b| {
        let fav_a = (a.flags & CONTACT_FLAG_FAVOURITE) != 0;
        let fav_b = (b.flags & CONTACT_FLAG_FAVOURITE) != 0;
        fav_b
            .cmp(&fav_a)
            .then_with(|| {
                let wa = written.get(&a.key).copied().unwrap_or(0);
                let wb = written.get(&b.key).copied().unwrap_or(0);
                wb.cmp(&wa)
            })
            .then_with(|| b.last_advert.cmp(&a.last_advert))
    });

    let held = existing_saved.len();
    let room = target.max_contacts.map(|max| max.saturating_sub(held));
    let overflow = room
        .map(|r| contacts.len().saturating_sub(r))
        .unwrap_or(0);
    let existing_secrets: HashSet<String> = target
        .existing_channel_secrets
        .iter()
        .map(|s| s.to_ascii_lowercase())
        .collect();
    let channels_to_add = file
        .radio
        .channels
        .iter()
        .filter(|c| !existing_secrets.contains(&c.secret.to_ascii_lowercase()))
        .count();
    let same_radio = target.self_key.eq_ignore_ascii_case(&file.radio.public_key);
    let has_key = file.key.is_some();
    let can_key = has_key && !same_radio;

    let mut available_parts: BTreeSet<String> = BTreeSet::new();
    available_parts.insert("settings".to_string());
    available_parts.insert("app".to_string());
    if can_key {
        available_parts.insert("key".to_string());
    }
    if !file.radio.channels.is_empty() {
        available_parts.insert("channels".to_string());
    }
    if !contacts.is_empty() {
        available_parts.insert("contacts".to_string());
    }
    if !file.history.messages.is_empty() && (same_radio || can_key) {
        available_parts.insert("chats".to_string());
    }

    let saved_ms = parse_iso_rfc3339_ms(&file.saved).unwrap_or(0);
    let summary = RestorePlanSummary {
        saved_ms,
        same_radio,
        radio_name: file.radio.name.clone(),
        radio_key: file.radio.public_key.clone(),
        has_private_key: has_key,
        contacts_to_add: contacts.len(),
        room,
        overflow,
        channels_to_add,
        total_channels: file.radio.channels.len(),
        messages: file.history.messages.len(),
        chats: chat_set.len(),
        available_parts: available_parts.into_iter().collect(),
    };
    (summary, contacts)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::history::{ChannelInput, HistorySelf};

    #[test]
    fn backup_round_trip_and_plan_work() {
        let mut priv_key = [0x22u8; 64];
        priv_key[0] &= !7;
        priv_key[31] &= 0x7f;
        priv_key[31] |= 0x40;
        let pub_bytes = public_key_of(&priv_key).unwrap();
        let pub_hex = meshcore_protocol::bytes::to_hex(&pub_bytes);
        let priv_hex = meshcore_protocol::bytes::to_hex(&priv_key);

        let now = 1_762_900_000_000i64;
        let hist = WriteHistoryInput {
            self_info: Some(HistorySelf {
                key: pub_hex.clone(),
                name: "BaseNode".into(),
                prefix: pub_hex[..12].to_string(),
            }),
            channels: vec![ChannelInput {
                index: 0,
                name: "Public".into(),
                secret: "8b".repeat(16),
            }],
            contacts: vec![],
            removed: vec![],
            messages: vec![],
            app: "Ommesh 1.0".into(),
            now_ms: now,
        };
        let file = write_backup(WriteBackupInput {
            history_input: hist,
            private_key_hex: Some(priv_hex),
            radio_settings: BackupRadioSettings {
                tx_power: Some(20),
                ble_pin: Some(123456),
                ..Default::default()
            },
            app_settings: Map::new(),
            routing_json: None,
            channel_regions: BTreeMap::new(),
        })
        .unwrap();

        let json = serde_json::to_string(&file).unwrap();
        let parsed = parse_backup(&json).unwrap();
        assert_eq!(parsed.format, BACKUP_FORMAT);
        assert_eq!(parsed.radio.public_key, pub_hex);
        assert!(parsed.key.is_some());

        let (plan, _) = plan_restore(
            &parsed,
            &RestoreTargetInfo {
                self_key: &"cc".repeat(32),
                max_contacts: Some(100),
                existing_contacts: &[],
                existing_channel_secrets: &[],
                now_ms: now,
            },
        );
        assert!(!plan.same_radio);
        assert!(plan.has_private_key);
        assert!(plan.available_parts.contains(&"key".to_string()));
        assert_eq!(plan.channels_to_add, 1);
    }
}
