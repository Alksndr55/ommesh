//! Ommesh history file v1 (`ommesh-history`) writer, strict reader/validator,
//! and import planner.
//!
//! Pure sans-IO 1-to-1 Rust port of `apps/web/src/lib/history/format.ts` and
//! `apps/web/src/lib/history/plan.ts`, strictly conforming to
//! `docs/schema/history-v1.json` with zero extra crate dependencies.

use std::collections::{BTreeMap, BTreeSet};
use std::fmt;

use meshcore_protocol::codes::{
    ADV_TYPE_CHAT, ADV_TYPE_REPEATER, ADV_TYPE_ROOM, ADV_TYPE_SENSOR, OUT_PATH_UNKNOWN,
    PUB_KEY_PREFIX_SIZE, TXT_TYPE_CLI_COMMAND, TXT_TYPE_CLI_DATA, TXT_TYPE_PLAIN,
    TXT_TYPE_SIGNED_PLAIN,
};
use serde::{Deserialize, Deserializer, Serialize};
use serde_json::Value;

use crate::routing::{contact_route, encode_route};

pub const HISTORY_FORMAT: &str = "ommesh-history";
pub const HISTORY_VERSION: u32 = 1;
pub const HISTORY_SCHEMA: &str =
    "https://raw.githubusercontent.com/cm4ker/ommesh/master/docs/schema/history-v1.json";

/// How long heard-but-unsaved nodes are kept when importing history (7 days).
pub const UNSAVED_KEEP_MS: i64 = 7 * 24 * 3_600_000;

const PUB_KEY_PREFIX_HEX_LEN: usize = PUB_KEY_PREFIX_SIZE * 2;
const MAX_SAFE_INTEGER: i64 = 9_007_199_254_740_991;

// ---- Error types ----

/// Why a file could not be read as a history: not one at all, one from a newer
/// app, or one with a field wrong at `path`.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub enum HistoryErrorKind {
    NotHistory,
    Newer,
    Field,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct HistoryFileError {
    pub kind: HistoryErrorKind,
    pub path: String,
    pub message: String,
}

impl HistoryFileError {
    pub fn not_history() -> Self {
        Self {
            kind: HistoryErrorKind::NotHistory,
            path: String::new(),
            message: "not a history file".to_string(),
        }
    }

    pub fn newer() -> Self {
        Self {
            kind: HistoryErrorKind::Newer,
            path: String::new(),
            message: "the history file is of a newer version".to_string(),
        }
    }

    pub fn field(path: impl Into<String>) -> Self {
        let path = path.into();
        let message = format!("the history file is wrong at {path}");
        Self {
            kind: HistoryErrorKind::Field,
            path,
            message,
        }
    }
}

impl fmt::Display for HistoryFileError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.write_str(&self.message)
    }
}

impl std::error::Error for HistoryFileError {}

// ---- Schema data types ----

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub enum ContactKind {
    Chat,
    Repeater,
    Room,
    Sensor,
}

impl ContactKind {
    pub fn from_adv_type(adv_type: u8) -> Self {
        match adv_type {
            ADV_TYPE_REPEATER => Self::Repeater,
            ADV_TYPE_ROOM => Self::Room,
            ADV_TYPE_SENSOR => Self::Sensor,
            _ => Self::Chat,
        }
    }

    pub fn to_adv_type(self) -> u8 {
        match self {
            Self::Chat => ADV_TYPE_CHAT,
            Self::Repeater => ADV_TYPE_REPEATER,
            Self::Room => ADV_TYPE_ROOM,
            Self::Sensor => ADV_TYPE_SENSOR,
        }
    }

    fn from_str_strict(s: &str) -> Option<Self> {
        match s {
            "chat" => Some(Self::Chat),
            "repeater" => Some(Self::Repeater),
            "room" => Some(Self::Room),
            "sensor" => Some(Self::Sensor),
            _ => None,
        }
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub enum ContactOn {
    Radio,
    Removed,
    Heard,
}

impl ContactOn {
    fn from_str_strict(s: &str) -> Option<Self> {
        match s {
            "radio" => Some(Self::Radio),
            "removed" => Some(Self::Removed),
            "heard" => Some(Self::Heard),
            _ => None,
        }
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub enum RemovedBy {
    You,
    Tidy,
    Radio,
}

impl RemovedBy {
    fn from_str_strict(s: &str) -> Option<Self> {
        match s {
            "you" => Some(Self::You),
            "tidy" => Some(Self::Tidy),
            "radio" => Some(Self::Radio),
            _ => None,
        }
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub enum HistoryDirection {
    In,
    Out,
}

impl HistoryDirection {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::In => "in",
            Self::Out => "out",
        }
    }

    fn from_str_strict(s: &str) -> Option<Self> {
        match s {
            "in" => Some(Self::In),
            "out" => Some(Self::Out),
            _ => None,
        }
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub enum HistoryMessageStatus {
    Queued,
    Sending,
    Sent,
    Delivered,
    Unheard,
    Unconfirmed,
    Failed,
}

impl HistoryMessageStatus {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Queued => "queued",
            Self::Sending => "sending",
            Self::Sent => "sent",
            Self::Delivered => "delivered",
            Self::Unheard => "unheard",
            Self::Unconfirmed => "unconfirmed",
            Self::Failed => "failed",
        }
    }

    pub fn from_str_strict(s: &str) -> Option<Self> {
        match s {
            "queued" => Some(Self::Queued),
            "sending" => Some(Self::Sending),
            "sent" => Some(Self::Sent),
            "delivered" => Some(Self::Delivered),
            "unheard" => Some(Self::Unheard),
            "unconfirmed" => Some(Self::Unconfirmed),
            "failed" => Some(Self::Failed),
            _ => None,
        }
    }
}

/// A chat is named by what stays the same on every radio: a channel's secret,
/// a node's full key, or a key prefix.
#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(untagged)]
pub enum HistoryChat {
    Channel { channel: String },
    Contact { contact: String },
    Prefix { prefix: String },
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct HistoryChannel {
    pub secret: String,
    pub name: String,
}

fn deserialize_tri_state_route<'de, D>(
    deserializer: D,
) -> Result<Option<Option<Vec<String>>>, D::Error>
where
    D: Deserializer<'de>,
{
    Ok(Some(Option::<Vec<String>>::deserialize(deserializer)?))
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct HistoryContact {
    pub key: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub name: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub kind: Option<ContactKind>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub on: Option<ContactOn>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub removed_by: Option<RemovedBy>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub flags: Option<u8>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub lat: Option<f64>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub lon: Option<f64>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub last_advert: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub last_heard: Option<String>,
    /// Tri-state matching JSON schema:
    /// - `None`: omitted
    /// - `Some(None)`: `"route": null` (no route, floods)
    /// - `Some(Some(vec![]))`: `"route": []` (0-hop direct neighbour)
    /// - `Some(Some(hashes))`: `"route": [...]`
    #[serde(
        default,
        skip_serializing_if = "Option::is_none",
        deserialize_with = "deserialize_tri_state_route"
    )]
    pub route: Option<Option<Vec<String>>>,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct HistoryEcho {
    pub path: Vec<String>,
    pub snr: f64,
}

#[derive(Clone, Debug, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct HistoryFrom {
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub name: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub key: Option<String>,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct HistoryMessage {
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub id: Option<String>,
    pub chat: HistoryChat,
    pub direction: HistoryDirection,
    pub text: String,
    pub sent_at: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub received_at: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub from: Option<HistoryFrom>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub room_post: Option<bool>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub snr: Option<f64>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub hops: Option<u8>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub status: Option<HistoryMessageStatus>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub round_trip_ms: Option<u64>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub error: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub route: Option<Vec<String>>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub echoes: Option<Vec<HistoryEcho>>,
}

#[derive(Clone, Debug, Default, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct HistoryBody {
    #[serde(default)]
    pub channels: Vec<HistoryChannel>,
    #[serde(default)]
    pub contacts: Vec<HistoryContact>,
    #[serde(default)]
    pub messages: Vec<HistoryMessage>,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct HistoryRadio {
    pub key: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub name: Option<String>,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct HistoryFile {
    #[serde(rename = "$schema", default, skip_serializing_if = "Option::is_none")]
    pub schema: Option<String>,
    pub format: String,
    pub version: u32,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub exported_at: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub app: Option<String>,
    pub radio: HistoryRadio,
    #[serde(default)]
    pub channels: Vec<HistoryChannel>,
    #[serde(default)]
    pub contacts: Vec<HistoryContact>,
    #[serde(default)]
    pub messages: Vec<HistoryMessage>,
}

impl HistoryFile {
    pub fn body(&self) -> HistoryBody {
        HistoryBody {
            channels: self.channels.clone(),
            contacts: self.contacts.clone(),
            messages: self.messages.clone(),
        }
    }

    pub fn into_body(self) -> HistoryBody {
        HistoryBody {
            channels: self.channels,
            contacts: self.contacts,
            messages: self.messages,
        }
    }
}

// ---- UTC RFC 3339 date/time helpers (zero dependencies) ----

fn is_leap_year(year: i32) -> bool {
    (year % 4 == 0 && year % 100 != 0) || (year % 400 == 0)
}

fn days_in_month(year: i32, month: u32) -> u32 {
    match month {
        1 | 3 | 5 | 7 | 8 | 10 | 12 => 31,
        4 | 6 | 9 | 11 => 30,
        2 => {
            if is_leap_year(year) {
                29
            } else {
                28
            }
        }
        _ => 0,
    }
}

/// Howard Hinnant's civil-from-days algorithm (days since 1970-01-01 -> `(year, month, day)`).
fn civil_from_days(z: i64) -> (i32, u32, u32) {
    let z = z + 719_468;
    let era = if z >= 0 { z } else { z - 146_096 } / 146_097;
    let doe = (z - era * 146_097) as u64;
    let yoe = (doe - doe / 1460 + doe / 36524 - doe / 146_096) / 365;
    let y = yoe as i64 + era * 400;
    let doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
    let mp = (5 * doy + 2) / 153;
    let d = doy - (153 * mp + 2) / 5 + 1;
    let m = if mp < 10 { mp + 3 } else { mp - 9 };
    let year = (y + if m <= 2 { 1 } else { 0 }) as i32;
    (year, m as u32, d as u32)
}

/// Howard Hinnant's days-from-civil algorithm (`(year, month, day)` -> days since 1970-01-01).
fn days_from_civil(y: i32, m: u32, d: u32) -> i64 {
    let y = y as i64 - if m <= 2 { 1 } else { 0 };
    let era = if y >= 0 { y } else { y - 399 } / 400;
    let yoe = (y - era * 400) as u64;
    let m = m as u64;
    let d = d as u64;
    let doy = (153 * (if m > 2 { m - 3 } else { m + 9 }) + 2) / 5 + d - 1;
    let doe = yoe * 365 + yoe / 4 - yoe / 100 + doy;
    era * 146_097 + doe as i64 - 719_468
}

/// Formats a Unix millisecond timestamp as UTC ISO-8601 / RFC 3339 matching
/// JavaScript's `new Date(ms).toISOString()` (`YYYY-MM-DDTHH:MM:SS.sssZ`).
pub fn format_iso_utc(ms: i64) -> String {
    let total_secs = ms.div_euclid(1000);
    let millis = ms.rem_euclid(1000) as u32;
    let days = total_secs.div_euclid(86_400);
    let sec_of_day = total_secs.rem_euclid(86_400) as u32;
    let hour = sec_of_day / 3600;
    let min = (sec_of_day % 3600) / 60;
    let sec = sec_of_day % 60;
    let (year, month, day) = civil_from_days(days);
    if (0..=9999).contains(&year) {
        format!("{year:04}-{month:02}-{day:02}T{hour:02}:{min:02}:{sec:02}.{millis:03}Z")
    } else if year < 0 {
        let abs_y = year.unsigned_abs();
        format!("-{abs_y:06}-{month:02}-{day:02}T{hour:02}:{min:02}:{sec:02}.{millis:03}Z")
    } else {
        format!("+{year:06}-{month:02}-{day:02}T{hour:02}:{min:02}:{sec:02}.{millis:03}Z")
    }
}

fn parse_digits(bytes: &[u8]) -> Option<u32> {
    if bytes.is_empty() {
        return None;
    }
    let mut val: u32 = 0;
    for &b in bytes {
        if !b.is_ascii_digit() {
            return None;
        }
        val = val.checked_mul(10)?.checked_add((b - b'0') as u32)?;
    }
    Some(val)
}

/// Strictly parses an RFC 3339 timestamp matching
/// `^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(?:\.\d+)?(?:Z|[+-]\d{2}:\d{2})$`
/// into Unix epoch milliseconds.
///
/// Validates calendar day ranges (including leap years), clock ranges
/// (`00..=23`, `00..=59`, `00..=59`), and timezone offsets (`00..=23`, `00..=59`).
pub fn parse_iso_rfc3339_ms(s: &str) -> Option<i64> {
    let bytes = s.as_bytes();
    if bytes.len() < 20 {
        return None;
    }
    if bytes[4] != b'-'
        || bytes[7] != b'-'
        || bytes[10] != b'T'
        || bytes[13] != b':'
        || bytes[16] != b':'
    {
        return None;
    }

    let year = parse_digits(&bytes[0..4])? as i32;
    let month = parse_digits(&bytes[5..7])?;
    let day = parse_digits(&bytes[8..10])?;
    let hour = parse_digits(&bytes[11..13])?;
    let min = parse_digits(&bytes[14..16])?;
    let sec = parse_digits(&bytes[17..19])?;

    if !(1..=12).contains(&month) {
        return None;
    }
    let max_day = days_in_month(year, month);
    if day < 1 || day > max_day {
        return None;
    }
    if hour > 23 || min > 59 || sec > 59 {
        return None;
    }

    let mut pos = 19;
    let mut millis: i64 = 0;
    if bytes.get(pos) == Some(&b'.') {
        pos += 1;
        let frac_start = pos;
        while pos < bytes.len() && bytes[pos].is_ascii_digit() {
            pos += 1;
        }
        let frac_len = pos - frac_start;
        if frac_len == 0 {
            return None;
        }
        // Take up to 3 digits for millisecond precision, right-padding with zeros.
        let mut mult: i64 = 100;
        for &b in &bytes[frac_start..(frac_start + frac_len.min(3))] {
            millis += ((b - b'0') as i64) * mult;
            mult /= 10;
        }
    }

    let offset_secs: i64 = match bytes.get(pos) {
        Some(&b'Z') => {
            pos += 1;
            0
        }
        Some(&sign @ (b'+' | b'-')) => {
            if bytes.len() - pos != 6 || bytes[pos + 3] != b':' {
                return None;
            }
            let tz_h = parse_digits(&bytes[pos + 1..pos + 3])?;
            let tz_m = parse_digits(&bytes[pos + 4..pos + 6])?;
            if tz_h > 23 || tz_m > 59 {
                return None;
            }
            pos += 6;
            let mag = (tz_h as i64) * 3600 + (tz_m as i64) * 60;
            if sign == b'+' {
                mag
            } else {
                -mag
            }
        }
        _ => return None,
    };

    if pos != bytes.len() {
        return None;
    }

    let days = days_from_civil(year, month, day);
    let local_secs = days
        .checked_mul(86_400)?
        .checked_add((hour as i64) * 3600 + (min as i64) * 60 + (sec as i64))?;
    let utc_secs = local_secs.checked_sub(offset_secs)?;
    utc_secs.checked_mul(1000)?.checked_add(millis)
}

/// Builds a filesystem-safe export filename matching `historyFileName` in
/// `apps/web/src/lib/history/format.ts`: `ommesh-<sanitized>-YYYY-MM-DD.json`.
///
/// `tz_offset_min` is the local timezone offset in minutes ahead of UTC
/// (e.g. `+360` for UTC+6, `-300` for UTC-5, `0` for UTC; equivalent to
/// `-new Date().getTimezoneOffset()` in JavaScript).
pub fn history_file_name(radio_name: &str, now_ms: i64, tz_offset_min: i32) -> String {
    let mut sanitized = String::with_capacity(radio_name.len());
    let mut in_sep = false;
    for ch in radio_name.chars() {
        let is_sep = ch.is_whitespace()
            || matches!(
                ch,
                '\\' | '/' | ':' | '*' | '?' | '"' | '<' | '>' | '|' | '.'
            );
        if is_sep {
            if !in_sep {
                sanitized.push('-');
                in_sep = true;
            }
        } else {
            sanitized.push(ch);
            in_sep = false;
        }
    }
    let trimmed = sanitized.trim_matches('-');
    let name = if trimmed.is_empty() { "radio" } else { trimmed };

    let local_ms = now_ms.saturating_add((tz_offset_min as i64).saturating_mul(60_000));
    let days = local_ms.div_euclid(86_400_000);
    let (year, month, day) = civil_from_days(days);
    format!("ommesh-{name}-{year:04}-{month:02}-{day:02}.json")
}

// ---- Reading & strict validation ----

/// Parses and validates a JSON string as an Ommesh history file v1.
pub fn parse_history(text: &str) -> Result<HistoryFile, HistoryFileError> {
    let val: Value = serde_json::from_str(text).map_err(|_| HistoryFileError::not_history())?;
    read_history(&val)
}

/// Parses a JSON string that is either an `ommesh-history` file or an
/// `ommesh-backup` file (unwrapping its `.history` object automatically).
pub fn read_history_or_backup(text: &str) -> Result<HistoryFile, HistoryFileError> {
    let val: Value = serde_json::from_str(text).map_err(|_| HistoryFileError::not_history())?;
    if let Some(obj) = val.as_object() {
        if obj.get("format").and_then(Value::as_str) == Some("ommesh-backup") {
            let inner = obj.get("history").unwrap_or(&Value::Null);
            return read_history(inner);
        }
    }
    read_history(&val)
}

/// Strictly validates a parsed JSON value as an Ommesh history file v1.
///
/// Keys, secrets, and route hashes are normalized to lowercase. Absent lists
/// default to empty. Unknown fields are ignored. Any version `> HISTORY_VERSION`
/// returns [`HistoryErrorKind::Newer`].
pub fn read_history(val: &Value) -> Result<HistoryFile, HistoryFileError> {
    let Some(obj) = val.as_object() else {
        return Err(HistoryFileError::not_history());
    };
    if obj.get("format").and_then(Value::as_str) != Some(HISTORY_FORMAT) {
        return Err(HistoryFileError::not_history());
    }

    let version_val = obj
        .get("version")
        .ok_or_else(|| HistoryFileError::field("version"))?;
    let version = read_version(version_val)?;

    let radio_obj = obj
        .get("radio")
        .and_then(Value::as_object)
        .ok_or_else(|| HistoryFileError::field("radio"))?;
    let radio_key = read_hex(radio_obj.get("key"), "radio.key", is_key_hex)?;
    let radio_name = read_optional(radio_obj, "name", "radio", read_str)?;

    let channels = read_list(obj.get("channels"), "channels", read_channel)?;
    let contacts = read_list(obj.get("contacts"), "contacts", read_contact)?;
    let messages = read_list(obj.get("messages"), "messages", read_message)?;

    let exported_at = read_optional_root(obj, "exportedAt", read_time)?;
    let app = read_optional_root(obj, "app", read_str)?;

    Ok(HistoryFile {
        schema: None,
        format: HISTORY_FORMAT.to_string(),
        version,
        exported_at,
        app,
        radio: HistoryRadio {
            key: radio_key,
            name: radio_name,
        },
        channels,
        contacts,
        messages,
    })
}

fn read_version(val: &Value) -> Result<u32, HistoryFileError> {
    let Some(n) = val.as_number() else {
        return Err(HistoryFileError::field("version"));
    };
    if let Some(u) = n.as_u64() {
        if u < 1 {
            return Err(HistoryFileError::field("version"));
        }
        if u > HISTORY_VERSION as u64 {
            return Err(HistoryFileError::newer());
        }
        return Ok(u as u32);
    }
    if let Some(i) = n.as_i64() {
        if i < 1 {
            return Err(HistoryFileError::field("version"));
        }
        if i > HISTORY_VERSION as i64 {
            return Err(HistoryFileError::newer());
        }
        return Ok(i as u32);
    }
    if let Some(f) = n.as_f64() {
        if !f.is_finite() || f.fract() != 0.0 || f < 1.0 {
            return Err(HistoryFileError::field("version"));
        }
        if f > HISTORY_VERSION as f64 {
            return Err(HistoryFileError::newer());
        }
        return Ok(f as u32);
    }
    Err(HistoryFileError::field("version"))
}

fn read_channel(val: &Value, path: &str) -> Result<HistoryChannel, HistoryFileError> {
    let o = read_object(val, path)?;
    Ok(HistoryChannel {
        secret: read_hex(o.get("secret"), &format!("{path}.secret"), is_secret_hex)?,
        name: read_str_opt(o.get("name"), &format!("{path}.name"))?,
    })
}

fn read_contact(val: &Value, path: &str) -> Result<HistoryContact, HistoryFileError> {
    let o = read_object(val, path)?;
    let key = read_hex(o.get("key"), &format!("{path}.key"), is_key_hex)?;
    let name = read_optional(o, "name", path, read_str)?;
    let kind = read_optional(o, "kind", path, |v, p| {
        v.as_str()
            .and_then(ContactKind::from_str_strict)
            .ok_or_else(|| HistoryFileError::field(p))
    })?;
    let on = read_optional(o, "on", path, |v, p| {
        v.as_str()
            .and_then(ContactOn::from_str_strict)
            .ok_or_else(|| HistoryFileError::field(p))
    })?;
    let removed_by = read_optional(o, "removedBy", path, |v, p| {
        v.as_str()
            .and_then(RemovedBy::from_str_strict)
            .ok_or_else(|| HistoryFileError::field(p))
    })?;
    let flags = read_optional(o, "flags", path, |v, p| {
        read_int_range(v, p, 0, 255).map(|n| n as u8)
    })?;
    let lat = read_optional(o, "lat", path, |v, p| read_f64_range(v, p, -90.0, 90.0))?;
    let lon = read_optional(o, "lon", path, |v, p| read_f64_range(v, p, -180.0, 180.0))?;
    let last_advert = read_optional(o, "lastAdvert", path, read_time)?;
    let last_heard = read_optional(o, "lastHeard", path, read_time)?;
    let route = match o.get("route") {
        None => None,
        Some(Value::Null) => Some(None),
        Some(v) => Some(Some(read_route(v, &format!("{path}.route"))?)),
    };
    Ok(HistoryContact {
        key,
        name,
        kind,
        on,
        removed_by,
        flags,
        lat,
        lon,
        last_advert,
        last_heard,
        route,
    })
}

fn read_message(val: &Value, path: &str) -> Result<HistoryMessage, HistoryFileError> {
    let o = read_object(val, path)?;
    let direction = o
        .get("direction")
        .and_then(Value::as_str)
        .and_then(HistoryDirection::from_str_strict)
        .ok_or_else(|| HistoryFileError::field(format!("{path}.direction")))?;
    let chat = read_chat(o.get("chat"), &format!("{path}.chat"))?;
    let text = read_str_opt(o.get("text"), &format!("{path}.text"))?;
    let sent_at = read_time_opt(o.get("sentAt"), &format!("{path}.sentAt"))?;
    let id = read_optional(o, "id", path, read_str)?;
    let received_at = read_optional(o, "receivedAt", path, read_time)?;
    let from = match o.get("from") {
        None => None,
        Some(v) => {
            let from_path = format!("{path}.from");
            let from_obj = read_object(v, &from_path)?;
            let name = read_optional(from_obj, "name", &from_path, read_str)?;
            let key = read_optional(from_obj, "key", &from_path, |kv, kp| {
                read_hex(Some(kv), kp, is_key_start_hex)
            })?;
            Some(HistoryFrom { name, key })
        }
    };
    let room_post = read_optional(o, "roomPost", path, read_bool)?;
    let snr = read_optional(o, "snr", path, read_f64)?;
    let hops = read_optional(o, "hops", path, |v, p| {
        read_int_range(v, p, 0, 63).map(|n| n as u8)
    })?;
    let status = read_optional(o, "status", path, |v, p| {
        v.as_str()
            .and_then(HistoryMessageStatus::from_str_strict)
            .ok_or_else(|| HistoryFileError::field(p))
    })?;
    let round_trip_ms = read_optional(o, "roundTripMs", path, |v, p| {
        read_int_range(v, p, 0, MAX_SAFE_INTEGER).map(|n| n as u64)
    })?;
    let error = read_optional(o, "error", path, read_str)?;
    let route = read_optional(o, "route", path, read_route)?;
    let echoes = match o.get("echoes") {
        None => None,
        Some(v) => Some(read_list(Some(v), &format!("{path}.echoes"), |e, p| {
            let echo = read_object(e, p)?;
            let echo_path_val = echo
                .get("path")
                .ok_or_else(|| HistoryFileError::field(format!("{p}.path")))?;
            let path_vec = read_route(echo_path_val, &format!("{p}.path"))?;
            let snr_val = echo
                .get("snr")
                .ok_or_else(|| HistoryFileError::field(format!("{p}.snr")))?;
            let echo_snr = read_f64(snr_val, &format!("{p}.snr"))?;
            Ok(HistoryEcho {
                path: path_vec,
                snr: echo_snr,
            })
        })?),
    };

    Ok(HistoryMessage {
        id,
        chat,
        direction,
        text,
        sent_at,
        received_at,
        from,
        room_post,
        snr,
        hops,
        status,
        round_trip_ms,
        error,
        route,
        echoes,
    })
}

fn read_chat(val: Option<&Value>, path: &str) -> Result<HistoryChat, HistoryFileError> {
    let v = val.ok_or_else(|| HistoryFileError::field(path))?;
    let o = read_object(v, path)?;
    let count = usize::from(o.contains_key("channel"))
        + usize::from(o.contains_key("contact"))
        + usize::from(o.contains_key("prefix"));
    if count != 1 {
        return Err(HistoryFileError::field(path));
    }
    if let Some(ch) = o.get("channel") {
        return Ok(HistoryChat::Channel {
            channel: read_hex(Some(ch), &format!("{path}.channel"), is_secret_hex)?,
        });
    }
    if let Some(ct) = o.get("contact") {
        return Ok(HistoryChat::Contact {
            contact: read_hex(Some(ct), &format!("{path}.contact"), is_key_hex)?,
        });
    }
    Ok(HistoryChat::Prefix {
        prefix: read_hex(o.get("prefix"), &format!("{path}.prefix"), is_key_start_hex)?,
    })
}

fn read_route(val: &Value, path: &str) -> Result<Vec<String>, HistoryFileError> {
    let hashes = read_list(Some(val), path, |h, p| read_hex(Some(h), p, is_hash_hex))?;
    if hashes.len() > 63 {
        return Err(HistoryFileError::field(path));
    }
    if let Some(first) = hashes.first() {
        let width = first.len();
        if hashes.iter().any(|h| h.len() != width) {
            return Err(HistoryFileError::field(path));
        }
        if hashes.len() * width > 128 {
            return Err(HistoryFileError::field(path));
        }
    }
    Ok(hashes)
}

fn read_list<T, F>(
    val: Option<&Value>,
    path: &str,
    item: F,
) -> Result<Vec<T>, HistoryFileError>
where
    F: Fn(&Value, &str) -> Result<T, HistoryFileError>,
{
    let Some(v) = val else {
        return Ok(Vec::new());
    };
    let Some(arr) = v.as_array() else {
        return Err(HistoryFileError::field(path));
    };
    let mut out = Vec::with_capacity(arr.len());
    for (i, elem) in arr.iter().enumerate() {
        out.push(item(elem, &format!("{path}[{i}]"))?);
    }
    Ok(out)
}

fn read_optional<T, F>(
    obj: &serde_json::Map<String, Value>,
    key: &str,
    path: &str,
    read: F,
) -> Result<Option<T>, HistoryFileError>
where
    F: Fn(&Value, &str) -> Result<T, HistoryFileError>,
{
    match obj.get(key) {
        None => Ok(None),
        Some(v) => read(v, &format!("{path}.{key}")).map(Some),
    }
}

fn read_optional_root<T, F>(
    obj: &serde_json::Map<String, Value>,
    key: &str,
    read: F,
) -> Result<Option<T>, HistoryFileError>
where
    F: Fn(&Value, &str) -> Result<T, HistoryFileError>,
{
    match obj.get(key) {
        None => Ok(None),
        Some(v) => read(v, key).map(Some),
    }
}

fn read_object<'a>(
    val: &'a Value,
    path: &str,
) -> Result<&'a serde_json::Map<String, Value>, HistoryFileError> {
    val.as_object()
        .ok_or_else(|| HistoryFileError::field(path))
}

fn read_str(val: &Value, path: &str) -> Result<String, HistoryFileError> {
    val.as_str()
        .map(ToOwned::to_owned)
        .ok_or_else(|| HistoryFileError::field(path))
}

fn read_str_opt(val: Option<&Value>, path: &str) -> Result<String, HistoryFileError> {
    val.and_then(Value::as_str)
        .map(ToOwned::to_owned)
        .ok_or_else(|| HistoryFileError::field(path))
}

fn read_bool(val: &Value, path: &str) -> Result<bool, HistoryFileError> {
    val.as_bool().ok_or_else(|| HistoryFileError::field(path))
}

fn read_f64(val: &Value, path: &str) -> Result<f64, HistoryFileError> {
    let f = val.as_f64().ok_or_else(|| HistoryFileError::field(path))?;
    if !f.is_finite() {
        return Err(HistoryFileError::field(path));
    }
    Ok(f)
}

fn read_f64_range(val: &Value, path: &str, min: f64, max: f64) -> Result<f64, HistoryFileError> {
    let f = read_f64(val, path)?;
    if f < min || f > max {
        return Err(HistoryFileError::field(path));
    }
    Ok(f)
}

fn read_int_range(val: &Value, path: &str, min: i64, max: i64) -> Result<i64, HistoryFileError> {
    let Some(n) = val.as_number() else {
        return Err(HistoryFileError::field(path));
    };
    let i = if let Some(i) = n.as_i64() {
        i
    } else if let Some(u) = n.as_u64() {
        i64::try_from(u).map_err(|_| HistoryFileError::field(path))?
    } else if let Some(f) = n.as_f64() {
        if !f.is_finite() || f.fract() != 0.0 || f < (min as f64) || f > (max as f64) {
            return Err(HistoryFileError::field(path));
        }
        f as i64
    } else {
        return Err(HistoryFileError::field(path));
    };
    if i < min || i > max {
        return Err(HistoryFileError::field(path));
    }
    Ok(i)
}

fn read_time(val: &Value, path: &str) -> Result<String, HistoryFileError> {
    let Some(s) = val.as_str() else {
        return Err(HistoryFileError::field(path));
    };
    if parse_iso_rfc3339_ms(s).is_none() {
        return Err(HistoryFileError::field(path));
    }
    Ok(s.to_string())
}

fn read_time_opt(val: Option<&Value>, path: &str) -> Result<String, HistoryFileError> {
    match val {
        Some(v) => read_time(v, path),
        None => Err(HistoryFileError::field(path)),
    }
}

fn is_lower_hex(s: &str) -> bool {
    s.bytes()
        .all(|b| b.is_ascii_digit() || (b'a'..=b'f').contains(&b))
}

fn is_key_hex(s: &str) -> bool {
    s.len() == 64 && is_lower_hex(s)
}

fn is_secret_hex(s: &str) -> bool {
    s.len() == 32 && is_lower_hex(s)
}

fn is_key_start_hex(s: &str) -> bool {
    !s.is_empty() && s.len() <= 64 && s.len() % 2 == 0 && is_lower_hex(s)
}

fn is_hash_hex(s: &str) -> bool {
    matches!(s.len(), 2 | 4 | 6 | 8) && is_lower_hex(s)
}

fn read_hex<F>(val: Option<&Value>, path: &str, check: F) -> Result<String, HistoryFileError>
where
    F: Fn(&str) -> bool,
{
    let Some(s) = val.and_then(Value::as_str) else {
        return Err(HistoryFileError::field(path));
    };
    let lower = s.to_ascii_lowercase();
    if !check(&lower) {
        return Err(HistoryFileError::field(path));
    }
    Ok(lower)
}

// ---- Writing ----

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct HistorySelf {
    pub key: String,
    pub name: String,
    #[serde(default)]
    pub prefix: String,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ChannelInput {
    pub index: u8,
    pub name: String,
    pub secret: String,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ContactInput {
    pub key: String,
    #[serde(default)]
    pub prefix: String,
    #[serde(rename = "type")]
    pub kind: u8,
    #[serde(default)]
    pub flags: u8,
    pub out_path_len: u8,
    pub out_path: String,
    pub name: String,
    #[serde(default)]
    pub last_advert: u32,
    #[serde(default)]
    pub lat: f64,
    #[serde(default)]
    pub lon: f64,
    #[serde(default)]
    pub last_mod: u32,
    #[serde(default)]
    pub last_heard_at: Option<i64>,
    #[serde(default)]
    pub path_since: Option<i64>,
    #[serde(default)]
    pub unsaved: bool,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RemovedContactInput {
    pub contact: ContactInput,
    pub at: i64,
    pub by: RemovedBy,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct MessageInput {
    pub id: String,
    pub conversation: String,
    pub direction: HistoryDirection,
    pub text: String,
    #[serde(default)]
    pub sender: Option<String>,
    #[serde(default)]
    pub sender_prefix: Option<String>,
    pub timestamp: u32,
    pub received_at: i64,
    #[serde(default)]
    pub snr: Option<f64>,
    #[serde(default)]
    pub hops: Option<u8>,
    #[serde(default)]
    pub txt_type: u8,
    #[serde(default)]
    pub status: Option<HistoryMessageStatus>,
    #[serde(default)]
    pub round_trip_ms: Option<u64>,
    #[serde(default)]
    pub error: Option<String>,
    #[serde(default)]
    pub echoes: Vec<HistoryEcho>,
    #[serde(default)]
    pub route: Option<Vec<String>>,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct WriteHistoryInput {
    pub self_info: Option<HistorySelf>,
    pub channels: Vec<ChannelInput>,
    pub contacts: Vec<ContactInput>,
    pub removed: Vec<RemovedContactInput>,
    pub messages: Vec<MessageInput>,
    pub app: String,
    pub now_ms: i64,
}

/// Serializes a radio's chats, contacts, and messages into an `ommesh-history` v1
/// structure strictly conforming to `docs/schema/history-v1.json`.
///
/// Omits console lines (`TXT_TYPE_CLI_DATA`, `TXT_TYPE_CLI_COMMAND`) and channel
/// messages whose slot currently holds no channel.
pub fn write_history(input: &WriteHistoryInput) -> Result<HistoryFile, String> {
    let Some(self_info) = &input.self_info else {
        return Err("no radio".to_string());
    };

    let secrets: BTreeMap<u8, String> = input
        .channels
        .iter()
        .map(|c| (c.index, c.secret.to_ascii_lowercase()))
        .collect();

    let mut messages = Vec::with_capacity(input.messages.len());
    for m in &input.messages {
        if m.txt_type == TXT_TYPE_CLI_DATA || m.txt_type == TXT_TYPE_CLI_COMMAND {
            continue;
        }
        let chat = if let Some(rest) = m.conversation.strip_prefix("ch:") {
            let Ok(index) = rest.parse::<u8>() else {
                continue;
            };
            let Some(secret) = secrets.get(&index).filter(|s| !s.is_empty()) else {
                continue;
            };
            HistoryChat::Channel {
                channel: secret.clone(),
            }
        } else if let Some(key) = m.conversation.strip_prefix("c:") {
            HistoryChat::Contact {
                contact: key.to_ascii_lowercase(),
            }
        } else if let Some(prefix) = m.conversation.strip_prefix("p:") {
            HistoryChat::Prefix {
                prefix: prefix.to_ascii_lowercase(),
            }
        } else {
            return Err(format!("not a conversation id: {}", m.conversation));
        };
        messages.push(message_of(m, chat));
    }

    let channels = input
        .channels
        .iter()
        .map(|c| HistoryChannel {
            secret: c.secret.to_ascii_lowercase(),
            name: c.name.clone(),
        })
        .collect();

    let mut contacts = Vec::with_capacity(input.contacts.len() + input.removed.len());
    for c in &input.contacts {
        let on = if c.unsaved {
            ContactOn::Heard
        } else {
            ContactOn::Radio
        };
        contacts.push(contact_of(c, on, None));
    }
    for r in &input.removed {
        contacts.push(contact_of(&r.contact, ContactOn::Removed, Some(r.by)));
    }

    Ok(HistoryFile {
        schema: Some(HISTORY_SCHEMA.to_string()),
        format: HISTORY_FORMAT.to_string(),
        version: HISTORY_VERSION,
        exported_at: Some(format_iso_utc(input.now_ms)),
        app: Some(input.app.clone()),
        radio: HistoryRadio {
            key: self_info.key.to_ascii_lowercase(),
            name: Some(self_info.name.clone()),
        },
        channels,
        contacts,
        messages,
    })
}

fn message_of(m: &MessageInput, chat: HistoryChat) -> HistoryMessage {
    let from = if m.direction == HistoryDirection::In {
        let name = m.sender.as_ref().filter(|s| !s.is_empty()).cloned();
        let key = m
            .sender_prefix
            .as_ref()
            .filter(|s| !s.is_empty())
            .map(|s| s.to_ascii_lowercase());
        if name.is_some() || key.is_some() {
            Some(HistoryFrom { name, key })
        } else {
            None
        }
    } else {
        None
    };

    let echoes = if m.echoes.is_empty() {
        None
    } else {
        Some(
            m.echoes
                .iter()
                .map(|e| HistoryEcho {
                    path: e.path.iter().map(|h| h.to_ascii_lowercase()).collect(),
                    snr: e.snr,
                })
                .collect(),
        )
    };

    let route = m
        .route
        .as_ref()
        .map(|r| r.iter().map(|h| h.to_ascii_lowercase()).collect());

    HistoryMessage {
        id: Some(m.id.clone()),
        chat,
        direction: m.direction,
        text: m.text.clone(),
        sent_at: format_iso_utc(i64::from(m.timestamp) * 1000),
        received_at: Some(format_iso_utc(m.received_at)),
        from,
        room_post: if m.txt_type == TXT_TYPE_SIGNED_PLAIN {
            Some(true)
        } else {
            None
        },
        snr: m.snr,
        hops: m.hops,
        status: m.status,
        round_trip_ms: m.round_trip_ms,
        error: m.error.clone(),
        route,
        echoes,
    }
}

fn contact_of(
    c: &ContactInput,
    on: ContactOn,
    removed_by: Option<RemovedBy>,
) -> HistoryContact {
    let (lat, lon) = if c.lat != 0.0 || c.lon != 0.0 {
        (Some(c.lat), Some(c.lon))
    } else {
        (None, None)
    };
    let route = if c.out_path_len == OUT_PATH_UNKNOWN {
        Some(None)
    } else {
        Some(contact_route(c.out_path_len as i32, &c.out_path))
    };

    HistoryContact {
        key: c.key.to_ascii_lowercase(),
        name: Some(c.name.clone()),
        kind: Some(ContactKind::from_adv_type(c.kind)),
        on: Some(on),
        removed_by,
        flags: if c.flags != 0 { Some(c.flags) } else { None },
        lat,
        lon,
        last_advert: if c.last_advert != 0 {
            Some(format_iso_utc(i64::from(c.last_advert) * 1000))
        } else {
            None
        },
        last_heard: c.last_heard_at.map(format_iso_utc),
        route,
    }
}

// ---- Conversation mapping & import planning ----

/// Maps a history chat descriptor to this radio's conversation ID (`ch:<slot>`,
/// `c:<key>`, or `p:<prefix>`), or `None` for a channel secret that no slot holds.
pub fn conversation_of(
    chat: &HistoryChat,
    channel_slots: &BTreeMap<String, u8>,
) -> Option<String> {
    match chat {
        HistoryChat::Channel { channel } => {
            let index = channel_slots
                .get(channel)
                .or_else(|| channel_slots.get(&channel.to_ascii_lowercase()))?;
            Some(format!("ch:{index}"))
        }
        HistoryChat::Contact { contact } => Some(format!("c:{}", contact.to_ascii_lowercase())),
        HistoryChat::Prefix { prefix } => Some(format!("p:{}", prefix.to_ascii_lowercase())),
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub enum HistorySourceKind {
    Ommesh,
    MeshcoreApp,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PlanImportSource {
    pub kind: HistorySourceKind,
    pub radio_key: Option<String>,
    pub body: HistoryBody,
    #[serde(default)]
    pub console: usize,
}

impl PlanImportSource {
    pub fn from_history_file(file: HistoryFile) -> Self {
        let radio_key = Some(file.radio.key.clone());
        Self {
            kind: HistorySourceKind::Ommesh,
            radio_key,
            body: file.into_body(),
            console: 0,
        }
    }
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ImportTarget {
    pub self_info: HistorySelf,
    pub channels: Vec<ChannelInput>,
    pub contacts: Vec<ContactInput>,
    pub now_ms: i64,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SkippedChannel {
    pub name: String,
    pub messages: usize,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ImportLeft {
    pub channels: Vec<SkippedChannel>,
    pub console: usize,
    pub quiet_nodes: usize,
}

fn is_false(b: &bool) -> bool {
    !*b
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ImportedContact {
    pub key: String,
    pub prefix: String,
    #[serde(rename = "type")]
    pub kind: u8,
    pub flags: u8,
    pub out_path_len: u8,
    pub out_path: String,
    pub name: String,
    pub last_advert: u32,
    pub lat: f64,
    pub lon: f64,
    pub last_mod: u32,
    pub last_heard_at: Option<i64>,
    pub path_since: Option<i64>,
    #[serde(default, skip_serializing_if = "is_false")]
    pub unsaved: bool,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ImportedRemovedContact {
    pub contact: ImportedContact,
    pub at: i64,
    pub by: RemovedBy,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ImportedMessage {
    pub id: String,
    pub conversation: String,
    pub direction: HistoryDirection,
    pub text: String,
    pub sender: Option<String>,
    pub sender_prefix: Option<String>,
    pub timestamp: u32,
    pub received_at: i64,
    pub snr: Option<f64>,
    pub hops: Option<u8>,
    pub txt_type: u8,
    pub status: Option<HistoryMessageStatus>,
    pub round_trip_ms: Option<u64>,
    pub attempt: u32,
    pub error: Option<String>,
    pub echoes: Vec<HistoryEcho>,
    pub route: Option<Vec<String>>,
}

#[derive(Clone, Debug, Default, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ImportedHistory {
    pub messages: Vec<ImportedMessage>,
    pub contacts: Vec<ImportedContact>,
    pub removed: Vec<ImportedRemovedContact>,
    pub heard: Vec<ImportedContact>,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ImportPlan {
    pub kind: HistorySourceKind,
    pub history: ImportedHistory,
    pub chats: usize,
    pub from: Option<i64>,
    pub to: Option<i64>,
    pub left: ImportLeft,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(tag = "kind", rename_all = "camelCase", rename_all_fields = "camelCase")]
pub enum PlanImportError {
    OtherRadio { radio_key: String },
}

impl fmt::Display for PlanImportError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::OtherRadio { radio_key } => {
                let short: String = radio_key.chars().take(8).collect();
                write!(f, "this history belongs to radio {short}")
            }
        }
    }
}

impl std::error::Error for PlanImportError {}

/// Converts a single [`HistoryContact`] into an [`ImportedContact`], matching
/// `contactRecord` in `apps/web/src/lib/history/plan.ts`.
pub fn contact_record(c: &HistoryContact, now_ms: i64) -> ImportedContact {
    let key = c.key.to_ascii_lowercase();
    let prefix: String = key.chars().take(PUB_KEY_PREFIX_HEX_LEN).collect();

    let (has_route, out_path_len, out_path) = match c.route.as_ref().and_then(|r| r.as_ref()) {
        Some(hashes) => match encode_route(hashes, 1) {
            Some(enc) => (true, enc.out_path_len, enc.out_path_hex),
            None => (false, OUT_PATH_UNKNOWN, "0".repeat(128)),
        },
        None => (false, OUT_PATH_UNKNOWN, "0".repeat(128)),
    };

    let last_advert = c
        .last_advert
        .as_deref()
        .and_then(parse_iso_rfc3339_ms)
        .map(|ms| ms.div_euclid(1000).max(0) as u32)
        .unwrap_or(0);

    let last_heard_at = c
        .last_heard
        .as_deref()
        .and_then(parse_iso_rfc3339_ms)
        .map(|ms| ms.min(now_ms));

    let path_since = if has_route {
        Some((i64::from(last_advert) * 1000).min(now_ms))
    } else {
        None
    };

    ImportedContact {
        key,
        prefix,
        kind: c.kind.unwrap_or(ContactKind::Chat).to_adv_type(),
        flags: c.flags.unwrap_or(0),
        out_path_len,
        out_path,
        name: c.name.clone().unwrap_or_default(),
        last_advert,
        lat: c.lat.unwrap_or(0.0),
        lon: c.lon.unwrap_or(0.0),
        last_mod: last_advert,
        last_heard_at,
        path_since,
        unsaved: false,
    }
}

/// Plans importing a parsed history source into `target`, matching `planImport`
/// in `apps/web/src/lib/history/plan.ts` 1-to-1.
pub fn plan_import(
    source: &PlanImportSource,
    target: &ImportTarget,
) -> Result<ImportPlan, PlanImportError> {
    let self_key = target.self_info.key.to_ascii_lowercase();
    if let Some(ref rk) = source.radio_key {
        let rk_lower = rk.to_ascii_lowercase();
        if rk_lower != self_key {
            return Err(PlanImportError::OtherRadio {
                radio_key: rk_lower,
            });
        }
    }

    let now = target.now_ms;
    let self_prefix = if !target.self_info.prefix.is_empty() {
        target.self_info.prefix.to_ascii_lowercase()
    } else {
        self_key.chars().take(PUB_KEY_PREFIX_HEX_LEN).collect()
    };

    let mut contacts = Vec::new();
    let mut removed = Vec::new();
    let mut heard = Vec::new();
    let mut quiet_nodes = 0usize;

    for c in &source.body.contacts {
        let mut record = contact_record(c, now);
        match c.on {
            Some(ContactOn::Removed) => {
                removed.push(ImportedRemovedContact {
                    contact: record,
                    at: now,
                    by: c.removed_by.unwrap_or(RemovedBy::Radio),
                });
            }
            Some(ContactOn::Heard) => {
                if record
                    .last_heard_at
                    .is_some_and(|t| t >= now - UNSAVED_KEEP_MS)
                {
                    record.unsaved = true;
                    heard.push(record);
                } else {
                    quiet_nodes += 1;
                }
            }
            Some(ContactOn::Radio) | None => {
                contacts.push(record);
            }
        }
    }

    // Lookup order matches TS: target.contacts, contacts, removed, heard.
    let mut everyone: Vec<(String, String)> =
        Vec::with_capacity(target.contacts.len() + contacts.len() + removed.len() + heard.len());
    for c in &target.contacts {
        everyone.push((c.key.to_ascii_lowercase(), c.name.clone()));
    }
    for c in &contacts {
        everyone.push((c.key.clone(), c.name.clone()));
    }
    for r in &removed {
        everyone.push((r.contact.key.clone(), r.contact.name.clone()));
    }
    for h in &heard {
        everyone.push((h.key.clone(), h.name.clone()));
    }

    let name_of = |key_start: &str| -> Option<String> {
        if key_start.is_empty() {
            return None;
        }
        if self_key.starts_with(key_start) {
            return Some(target.self_info.name.clone());
        }
        everyone
            .iter()
            .find(|(k, _)| k.starts_with(key_start))
            .map(|(_, n)| n.clone())
    };

    let slots: BTreeMap<String, u8> = target
        .channels
        .iter()
        .map(|c| (c.secret.to_ascii_lowercase(), c.index))
        .collect();
    let channel_names: BTreeMap<String, String> = source
        .body
        .channels
        .iter()
        .map(|c| (c.secret.to_ascii_lowercase(), c.name.clone()))
        .collect();

    let mut skipped: Vec<SkippedChannel> = Vec::new();
    let mut messages = Vec::with_capacity(source.body.messages.len());

    for m in &source.body.messages {
        let Some(conversation) = conversation_of(&m.chat, &slots) else {
            let secret = match &m.chat {
                HistoryChat::Channel { channel } => channel.to_ascii_lowercase(),
                _ => String::new(),
            };
            let name = channel_names
                .get(&secret)
                .filter(|s| !s.is_empty())
                .cloned()
                .unwrap_or_else(|| secret.chars().take(8).collect());
            if let Some(entry) = skipped.iter_mut().find(|e| e.name == name) {
                entry.messages += 1;
            } else {
                skipped.push(SkippedChannel { name, messages: 1 });
            }
            continue;
        };

        let idx = messages.len();
        messages.push(imported_message(
            m,
            conversation,
            idx,
            &target.self_info.name,
            &self_prefix,
            &name_of,
        ));
    }

    let mut from: Option<i64> = None;
    let mut to: Option<i64> = None;
    let mut chat_set = BTreeSet::new();
    for m in &messages {
        chat_set.insert(m.conversation.as_str());
        from = Some(from.map_or(m.received_at, |cur| cur.min(m.received_at)));
        to = Some(to.map_or(m.received_at, |cur| cur.max(m.received_at)));
    }
    let chats = chat_set.len();

    Ok(ImportPlan {
        kind: source.kind,
        history: ImportedHistory {
            messages,
            contacts,
            removed,
            heard,
        },
        chats,
        from,
        to,
        left: ImportLeft {
            channels: skipped,
            console: source.console,
            quiet_nodes,
        },
    })
}

fn status_here(status: HistoryMessageStatus) -> HistoryMessageStatus {
    match status {
        HistoryMessageStatus::Queued => HistoryMessageStatus::Failed,
        HistoryMessageStatus::Sending => HistoryMessageStatus::Unconfirmed,
        other => other,
    }
}

fn imported_message<F>(
    m: &HistoryMessage,
    conversation: String,
    n: usize,
    self_name: &str,
    self_prefix: &str,
    name_of: &F,
) -> ImportedMessage
where
    F: Fn(&str) -> Option<String>,
{
    let sent_ms = parse_iso_rfc3339_ms(&m.sent_at).unwrap_or(0);
    let received_at = m
        .received_at
        .as_deref()
        .and_then(parse_iso_rfc3339_ms)
        .unwrap_or(sent_ms);
    let is_out = m.direction == HistoryDirection::Out;
    let is_channel = conversation.starts_with("ch:");

    let (sender, sender_prefix) = if is_out {
        (Some(self_name.to_string()), Some(self_prefix.to_string()))
    } else if is_channel {
        (
            m.from.as_ref().and_then(|f| f.name.clone()),
            m.from
                .as_ref()
                .and_then(|f| f.key.as_ref().map(|k| k.to_ascii_lowercase())),
        )
    } else {
        let peer: String = if let Some(rest) = conversation.strip_prefix("c:") {
            rest.chars().take(PUB_KEY_PREFIX_HEX_LEN).collect()
        } else if let Some(rest) = conversation.strip_prefix("p:") {
            rest.to_string()
        } else {
            conversation.clone()
        };
        let sp = m
            .from
            .as_ref()
            .and_then(|f| f.key.as_ref().map(|k| k.to_ascii_lowercase()))
            .unwrap_or(peer);
        let s = m
            .from
            .as_ref()
            .and_then(|f| f.name.clone())
            .or_else(|| name_of(&sp));
        (s, Some(sp))
    };

    let status = if is_out {
        Some(match m.status {
            Some(st) => status_here(st),
            None => {
                if is_channel {
                    HistoryMessageStatus::Sent
                } else {
                    HistoryMessageStatus::Unconfirmed
                }
            }
        })
    } else {
        None
    };

    let id = m
        .id
        .clone()
        .unwrap_or_else(|| format!("import:{n}:{sent_ms}"));
    let timestamp = sent_ms.div_euclid(1000).max(0) as u32;

    ImportedMessage {
        id,
        conversation,
        direction: m.direction,
        text: m.text.clone(),
        sender,
        sender_prefix,
        timestamp,
        received_at,
        snr: m.snr,
        hops: m.hops,
        txt_type: if m.room_post == Some(true) {
            TXT_TYPE_SIGNED_PLAIN
        } else {
            TXT_TYPE_PLAIN
        },
        status,
        round_trip_ms: m.round_trip_ms,
        attempt: 0,
        error: m.error.clone(),
        echoes: m.echoes.clone().unwrap_or_default(),
        route: m.route.clone(),
    }
}

/// Canonical deduplication key matching `Session.importHistory` in
/// `packages/meshcore/src/session.ts`.
pub fn dedup_message_key(
    conversation: &str,
    direction: &str,
    timestamp: u32,
    sender: Option<&str>,
    sender_prefix: Option<&str>,
    text: &str,
) -> String {
    let who = if direction == "in" && conversation.starts_with("ch:") {
        sender.unwrap_or("")
    } else {
        sender_prefix.unwrap_or("")
    };
    format!("{conversation}\n{direction}\n{timestamp}\n{who}\n{text}")
}

#[cfg(test)]
mod tests {
    use super::*;

    const SCHEMA_JSON: &str = include_str!("../../../docs/schema/history-v1.json");
    const EXAMPLE_JSON: &str = include_str!("../../../docs/schema/history-v1.example.json");

    const PUBLIC: &str = "8b3387e9c5cdea6ac9e5edbaa115cd72";
    const TEST_CH: &str = "9cd8fcf22a47333b591d96a2b848b73f";
    const NOW: i64 = 1_790_000_000_000;
    const S: u32 = 1_790_000_000;

    fn rep_hex(pair: &str) -> String {
        pair.repeat(32)
    }

    fn make_contact(key: &str, name: &str) -> ContactInput {
        ContactInput {
            key: key.to_string(),
            prefix: key[..12].to_string(),
            kind: ADV_TYPE_CHAT,
            flags: 0,
            out_path_len: OUT_PATH_UNKNOWN,
            out_path: "0".repeat(128),
            name: name.to_string(),
            last_advert: S - 600,
            lat: 0.0,
            lon: 0.0,
            last_mod: S - 600,
            last_heard_at: None,
            path_since: None,
            unsaved: false,
        }
    }

    fn make_message(n: u32, conversation: &str) -> MessageInput {
        MessageInput {
            id: format!("m{n}"),
            conversation: conversation.to_string(),
            direction: HistoryDirection::In,
            text: format!("text {n}"),
            sender: None,
            sender_prefix: None,
            timestamp: S - 1000 + n,
            received_at: i64::from(S - 1000 + n) * 1000 + 250,
            snr: None,
            hops: None,
            txt_type: TXT_TYPE_PLAIN,
            status: None,
            round_trip_ms: None,
            error: None,
            echoes: Vec::new(),
            route: None,
        }
    }

    fn sample_input() -> WriteHistoryInput {
        let self_key = rep_hex("a2");
        let bob_key = rep_hex("b0");
        let room_key = rep_hex("c0");
        let gone_key = rep_hex("e0");
        let hill_key = rep_hex("d0");

        let mut bob = make_contact(&bob_key, "Bob");
        bob.flags = 1;
        bob.lat = 54.951456;
        bob.lon = 73.396419;
        bob.out_path_len = 2;
        bob.out_path = format!("b93a{}", "0".repeat(124));
        bob.path_since = Some(i64::from(S - 600) * 1000);
        bob.last_heard_at = Some(NOW - 5000);

        let mut room = make_contact(&room_key, "Our room");
        room.kind = ADV_TYPE_ROOM;
        room.out_path_len = 0;
        room.path_since = Some(i64::from(S - 600) * 1000);

        let mut hill = make_contact(&hill_key, "Hill");
        hill.kind = ADV_TYPE_REPEATER;
        hill.last_heard_at = Some(NOW - 3_600_000);
        hill.unsaved = true;

        let gone = make_contact(&gone_key, "Gone");

        let mut m1 = make_message(1, "ch:0");
        m1.sender = Some("Alice".into());
        m1.text = "hi all".into();
        m1.snr = Some(7.5);
        m1.hops = Some(1);
        m1.echoes = vec![HistoryEcho {
            path: vec!["b9".into()],
            snr: 3.0,
        }];

        let mut m2 = make_message(2, "ch:2");
        m2.direction = HistoryDirection::Out;
        m2.sender = Some("Node-21".into());
        m2.sender_prefix = Some(self_key[..12].to_string());
        m2.status = Some(HistoryMessageStatus::Sent);
        m2.echoes = vec![
            HistoryEcho {
                path: vec!["01".into()],
                snr: 11.75,
            },
            HistoryEcho {
                path: vec!["b9".into(), "3a".into()],
                snr: 8.5,
            },
        ];

        let mut m3 = make_message(3, &format!("c:{bob_key}"));
        m3.sender = Some("Bob".into());
        m3.sender_prefix = Some(bob_key[..12].to_string());
        m3.snr = Some(12.5);
        m3.hops = Some(2);

        let mut m4 = make_message(4, &format!("c:{bob_key}"));
        m4.direction = HistoryDirection::Out;
        m4.sender = Some("Node-21".into());
        m4.sender_prefix = Some(self_key[..12].to_string());
        m4.status = Some(HistoryMessageStatus::Delivered);
        m4.round_trip_ms = Some(1200);
        m4.route = Some(vec!["b9".into(), "3a".into()]);

        let mut m5 = make_message(5, &format!("c:{bob_key}"));
        m5.direction = HistoryDirection::Out;
        m5.sender = Some("Node-21".into());
        m5.sender_prefix = Some(self_key[..12].to_string());
        m5.status = Some(HistoryMessageStatus::Failed);
        m5.error = Some("no route".into());

        let mut m6 = make_message(6, &format!("c:{room_key}"));
        m6.sender = Some("Carol".into());
        m6.sender_prefix = Some("ca01ca01".into());
        m6.txt_type = TXT_TYPE_SIGNED_PLAIN;

        let mut m7 = make_message(7, "p:f00df00df00d");
        m7.sender = None;
        m7.sender_prefix = Some("f00df00df00d".into());
        m7.text = "who am I".into();

        WriteHistoryInput {
            self_info: Some(HistorySelf {
                key: self_key.clone(),
                name: "Node-21".into(),
                prefix: self_key[..12].to_string(),
            }),
            channels: vec![
                ChannelInput {
                    index: 0,
                    name: "Public".into(),
                    secret: PUBLIC.into(),
                },
                ChannelInput {
                    index: 2,
                    name: "#test".into(),
                    secret: TEST_CH.into(),
                },
            ],
            contacts: vec![bob, room, hill],
            removed: vec![RemovedContactInput {
                contact: gone,
                at: NOW - 86_400_000,
                by: RemovedBy::You,
            }],
            messages: vec![m1, m2, m3, m4, m5, m6, m7],
            app: "Ommesh 0.4.0".into(),
            now_ms: NOW,
        }
    }

    fn sample_target() -> ImportTarget {
        let self_key = rep_hex("a2");
        ImportTarget {
            self_info: HistorySelf {
                key: self_key.clone(),
                name: "Node-21".into(),
                prefix: self_key[..12].to_string(),
            },
            channels: vec![
                ChannelInput {
                    index: 1,
                    name: "Public".into(),
                    secret: PUBLIC.into(),
                },
                ChannelInput {
                    index: 5,
                    name: "#test".into(),
                    secret: TEST_CH.into(),
                },
            ],
            contacts: Vec::new(),
            now_ms: NOW,
        }
    }

    // Minimal strict JSON Schema checker mirroring `apps/web/src/lib/history/schemaCheck.ts`.
    fn strict_schema_errors(root: &Value, value: &Value) -> Vec<String> {
        let mut errors = Vec::new();
        check_schema(root, root, value, "$", &mut errors);
        errors
    }

    fn check_schema(
        root: &Value,
        schema: &Value,
        v: &Value,
        path: &str,
        errors: &mut Vec<String>,
    ) {
        let Some(s_obj) = schema.as_object() else {
            return;
        };
        if let Some(ref_str) = s_obj.get("$ref").and_then(Value::as_str) {
            let def_name = ref_str.strip_prefix("#/$defs/").expect("valid $ref");
            let target = &root["$defs"][def_name];
            assert!(!target.is_null(), "missing $ref {ref_str}");
            check_schema(root, target, v, path, errors);
        }
        if let Some(one_of) = s_obj.get("oneOf").and_then(Value::as_array) {
            let mut matching = 0;
            for opt in one_of {
                let before = errors.len();
                check_schema(root, opt, v, path, errors);
                if errors.len() == before {
                    matching += 1;
                }
                errors.truncate(before);
            }
            if matching != 1 {
                errors.push(format!("{path}: matches {matching} of oneOf"));
            }
        }
        if let Some(c) = s_obj.get("const") {
            if v != c {
                errors.push(format!("{path}: not {c}"));
            }
        }
        if let Some(en) = s_obj.get("enum").and_then(Value::as_array) {
            if !en.contains(v) {
                errors.push(format!("{path}: not in enum"));
            }
        }
        if let Some(ty) = s_obj.get("type").and_then(Value::as_str) {
            let ok = match ty {
                "object" => v.is_object(),
                "array" => v.is_array(),
                "string" => v.is_string(),
                "number" => v.as_f64().is_some_and(f64::is_finite),
                "integer" => v.as_i64().is_some() || v.as_u64().is_some(),
                "boolean" => v.is_boolean(),
                "null" => v.is_null(),
                other => panic!("unknown type {other}"),
            };
            if !ok {
                errors.push(format!("{path}: not {ty}"));
                return;
            }
        }
        if let Some(s) = v.as_str() {
            if let Some(pat) = s_obj.get("pattern").and_then(Value::as_str) {
                let lower = s.to_ascii_lowercase();
                let ok = match pat {
                    "^[0-9a-fA-F]{64}$" => is_key_hex(&lower),
                    "^([0-9a-fA-F]{2}){1,32}$" => is_key_start_hex(&lower),
                    "^[0-9a-fA-F]{32}$" => is_secret_hex(&lower),
                    "^([0-9a-fA-F]{2}){1,4}$" => is_hash_hex(&lower),
                    other => panic!("unhandled pattern {other}"),
                };
                if !ok {
                    errors.push(format!("{path}: does not match {pat}"));
                }
            }
            if s_obj.get("format").and_then(Value::as_str) == Some("date-time")
                && parse_iso_rfc3339_ms(s).is_none()
            {
                errors.push(format!("{path}: not a date-time"));
            }
        }
        if let Some(n) = v.as_f64() {
            if let Some(min) = s_obj.get("minimum").and_then(Value::as_f64) {
                if n < min {
                    errors.push(format!("{path}: under {min}"));
                }
            }
            if let Some(max) = s_obj.get("maximum").and_then(Value::as_f64) {
                if n > max {
                    errors.push(format!("{path}: over {max}"));
                }
            }
        }
        if let Some(arr) = v.as_array() {
            if let Some(max_items) = s_obj.get("maxItems").and_then(Value::as_u64) {
                if arr.len() as u64 > max_items {
                    errors.push(format!("{path}: more than {max_items} items"));
                }
            }
            if let Some(items) = s_obj.get("items") {
                for (i, item) in arr.iter().enumerate() {
                    check_schema(root, items, item, &format!("{path}[{i}]"), errors);
                }
            }
        }
        if let Some(obj) = v.as_object() {
            if let Some(req) = s_obj.get("required").and_then(Value::as_array) {
                for k in req.iter().filter_map(Value::as_str) {
                    if !obj.contains_key(k) {
                        errors.push(format!("{path}.{k}: missing"));
                    }
                }
            }
            if let Some(props) = s_obj.get("properties").and_then(Value::as_object) {
                for (k, val) in obj {
                    if let Some(sub) = props.get(k) {
                        check_schema(root, sub, val, &format!("{path}.{k}"), errors);
                    } else {
                        errors.push(format!("{path}.{k}: not in the schema"));
                    }
                }
            }
        }
    }

    #[test]
    fn iso_utc_roundtrip_and_strict_rfc3339_validation() {
        assert_eq!(format_iso_utc(0), "1970-01-01T00:00:00.000Z");
        assert_eq!(
            format_iso_utc(parse_iso_rfc3339_ms("2026-09-28T14:03:11.000Z").unwrap()),
            "2026-09-28T14:03:11.000Z"
        );
        assert_eq!(
            parse_iso_rfc3339_ms("2026-09-28T16:03:11.5+02:00"),
            parse_iso_rfc3339_ms("2026-09-28T14:03:11.500Z")
        );
        assert_eq!(
            parse_iso_rfc3339_ms("2026-09-28T09:03:11.25-05:00"),
            parse_iso_rfc3339_ms("2026-09-28T14:03:11.250Z")
        );
        assert_eq!(
            parse_iso_rfc3339_ms("2026-09-28T14:03:11.123456Z"),
            parse_iso_rfc3339_ms("2026-09-28T14:03:11.123Z")
        );
        // Leap year checks.
        assert!(parse_iso_rfc3339_ms("2024-02-29T12:00:00Z").is_some());
        assert!(parse_iso_rfc3339_ms("2026-02-29T12:00:00Z").is_none());
        assert!(parse_iso_rfc3339_ms("2000-02-29T00:00:00Z").is_some());
        assert!(parse_iso_rfc3339_ms("1900-02-29T00:00:00Z").is_none());
        // Out of range clock/date/offset.
        assert!(parse_iso_rfc3339_ms("2026-13-01T00:00:00Z").is_none());
        assert!(parse_iso_rfc3339_ms("2026-04-31T00:00:00Z").is_none());
        assert!(parse_iso_rfc3339_ms("2026-09-28T24:00:00Z").is_none());
        assert!(parse_iso_rfc3339_ms("2026-09-28T12:60:00Z").is_none());
        assert!(parse_iso_rfc3339_ms("2026-09-28T12:00:60Z").is_none());
        assert!(parse_iso_rfc3339_ms("2026-09-28T12:00:00+24:00").is_none());
        assert!(parse_iso_rfc3339_ms("2026-09-28T12:00:00+02:60").is_none());
        assert!(parse_iso_rfc3339_ms("2026-09-28T12:00:00.").is_none());
        assert!(parse_iso_rfc3339_ms("yesterday").is_none());
        // Pre-epoch negative ms.
        assert_eq!(format_iso_utc(-1000), "1969-12-31T23:59:59.000Z");
        assert_eq!(parse_iso_rfc3339_ms("1969-12-31T23:59:59.000Z"), Some(-1000));
    }

    #[test]
    fn saved_history_follows_published_schema_strictly() {
        let schema: Value = serde_json::from_str(SCHEMA_JSON).unwrap();
        let file = write_history(&sample_input()).unwrap();
        let json = serde_json::to_value(&file).unwrap();
        assert_eq!(strict_schema_errors(&schema, &json), Vec::<String>::new());

        assert_eq!(file.exported_at.as_deref(), Some(format_iso_utc(NOW).as_str()));
        assert_eq!(
            file.radio,
            HistoryRadio {
                key: rep_hex("a2"),
                name: Some("Node-21".into()),
            }
        );
        let summary: Vec<(Option<&str>, Option<ContactOn>)> = file
            .contacts
            .iter()
            .map(|c| (c.name.as_deref(), c.on))
            .collect();
        assert_eq!(
            summary,
            vec![
                (Some("Bob"), Some(ContactOn::Radio)),
                (Some("Our room"), Some(ContactOn::Radio)),
                (Some("Hill"), Some(ContactOn::Heard)),
                (Some("Gone"), Some(ContactOn::Removed)),
            ]
        );
        assert_eq!(
            file.contacts[0].route,
            Some(Some(vec!["b9".into(), "3a".into()]))
        );
        assert_eq!(file.contacts[1].route, Some(Some(vec![])));
        assert_eq!(file.contacts[2].route, Some(None));
        assert_eq!(file.contacts[3].removed_by, Some(RemovedBy::You));
    }

    #[test]
    fn roundtrip_write_read_plan_import_across_channel_slots() {
        let input = sample_input();
        let file = write_history(&input).unwrap();
        let text = serde_json::to_string(&file).unwrap();
        let parsed = read_history_or_backup(&text).unwrap();
        let plan = plan_import(
            &PlanImportSource::from_history_file(parsed),
            &sample_target(),
        )
        .unwrap();

        assert_eq!(plan.history.messages.len(), input.messages.len());
        assert_eq!(plan.history.messages[0].conversation, "ch:1");
        assert_eq!(plan.history.messages[1].conversation, "ch:5");
        assert_eq!(plan.history.messages[2].conversation, format!("c:{}", rep_hex("b0")));
        assert_eq!(plan.history.messages[3].route, Some(vec!["b9".into(), "3a".into()]));
        assert_eq!(plan.history.messages[3].round_trip_ms, Some(1200));
        assert_eq!(plan.history.messages[4].error.as_deref(), Some("no route"));
        assert_eq!(plan.history.messages[5].txt_type, TXT_TYPE_SIGNED_PLAIN);
        assert_eq!(plan.history.messages[6].conversation, "p:f00df00df00d");
        assert_eq!(plan.history.messages[6].sender, None);
        assert_eq!(
            plan.history.messages[6].sender_prefix.as_deref(),
            Some("f00df00df00d")
        );

        assert_eq!(plan.history.contacts.len(), 2);
        assert_eq!(plan.history.contacts[0].name, "Bob");
        assert_eq!(plan.history.contacts[0].out_path_len, 2);
        assert!(plan.history.contacts[0].out_path.starts_with("b93a"));
        assert_eq!(plan.history.contacts[0].out_path.len(), 128);
        assert_eq!(plan.history.contacts[1].name, "Our room");
        assert_eq!(plan.history.contacts[1].out_path_len, 0);

        assert_eq!(plan.history.heard.len(), 1);
        assert_eq!(plan.history.heard[0].name, "Hill");
        assert!(plan.history.heard[0].unsaved);

        assert_eq!(plan.history.removed.len(), 1);
        assert_eq!(plan.history.removed[0].contact.name, "Gone");
        assert_eq!(plan.history.removed[0].at, NOW);
        assert_eq!(plan.history.removed[0].by, RemovedBy::You);

        assert!(plan.left.channels.is_empty());
        assert_eq!(plan.left.quiet_nodes, 0);
        assert_eq!(plan.chats, 5);
    }

    #[test]
    fn omits_orphaned_channel_slots_and_console_messages() {
        let mut input = sample_input();
        let mut cli_data = make_message(10, &format!("c:{}", rep_hex("d0")));
        cli_data.txt_type = TXT_TYPE_CLI_DATA;
        let mut cli_cmd = make_message(11, &format!("c:{}", rep_hex("d0")));
        cli_cmd.txt_type = TXT_TYPE_CLI_COMMAND;
        input.messages = vec![make_message(9, "ch:7"), cli_data, cli_cmd];

        let file = write_history(&input).unwrap();
        assert!(file.messages.is_empty());

        // Missing self_info errors.
        input.self_info = None;
        assert_eq!(write_history(&input), Err("no radio".to_string()));
    }

    #[test]
    fn documentation_example_follows_schema_and_imports_cleanly() {
        let schema: Value = serde_json::from_str(SCHEMA_JSON).unwrap();
        let example_val: Value = serde_json::from_str(EXAMPLE_JSON).unwrap();
        assert_eq!(
            strict_schema_errors(&schema, &example_val),
            Vec::<String>::new()
        );

        let file = parse_history(EXAMPLE_JSON).unwrap();
        let radio_key = file.radio.key.clone();
        let target = ImportTarget {
            self_info: HistorySelf {
                key: radio_key.clone(),
                name: "Node-21".into(),
                prefix: radio_key[..12].to_string(),
            },
            channels: vec![ChannelInput {
                index: 0,
                name: "Public".into(),
                secret: PUBLIC.into(),
            }],
            contacts: Vec::new(),
            now_ms: parse_iso_rfc3339_ms("2026-09-28T15:00:00Z").unwrap(),
        };
        let plan = plan_import(&PlanImportSource::from_history_file(file), &target).unwrap();

        assert_eq!(plan.history.messages.len(), 5);
        assert_eq!(
            plan.left.channels,
            vec![SkippedChannel {
                name: "5d41402a".into(),
                messages: 1,
            }]
        );

        let kolya = plan
            .history
            .messages
            .iter()
            .find(|m| m.text == "ты где?")
            .unwrap();
        assert_eq!(
            kolya.received_at,
            parse_iso_rfc3339_ms("2026-09-28T14:01:10.000Z").unwrap()
        );
        assert_eq!(kolya.sender_prefix.as_deref(), Some("b0c4e1f27a9d"));
        assert_eq!(
            kolya.id,
            format!(
                "import:2:{}",
                parse_iso_rfc3339_ms("2026-09-28T14:01:10.000Z").unwrap()
            )
        );

        let contact_names: Vec<&str> = plan
            .history
            .contacts
            .iter()
            .map(|c| c.name.as_str())
            .collect();
        assert_eq!(contact_names, vec!["Kolya", "Club room"]);

        let heard_names: Vec<&str> = plan
            .history
            .heard
            .iter()
            .map(|c| c.name.as_str())
            .collect();
        assert_eq!(heard_names, vec!["AMUR-21"]);

        let removed_summary: Vec<(&str, RemovedBy)> = plan
            .history
            .removed
            .iter()
            .map(|r| (r.contact.name.as_str(), r.by))
            .collect();
        assert_eq!(removed_summary, vec![("Old friend", RemovedBy::You)]);
    }

    #[test]
    fn queued_and_sending_outbound_messages_transition_on_import() {
        let mut input = sample_input();
        let bob = rep_hex("b0");
        let mut m_q = make_message(1, &format!("c:{bob}"));
        m_q.direction = HistoryDirection::Out;
        m_q.status = Some(HistoryMessageStatus::Queued);
        let mut m_s = make_message(2, &format!("c:{bob}"));
        m_s.direction = HistoryDirection::Out;
        m_s.status = Some(HistoryMessageStatus::Sending);
        input.messages = vec![m_q, m_s];

        let file = write_history(&input).unwrap();
        let plan = plan_import(
            &PlanImportSource::from_history_file(file),
            &sample_target(),
        )
        .unwrap();
        let statuses: Vec<Option<HistoryMessageStatus>> =
            plan.history.messages.iter().map(|m| m.status).collect();
        assert_eq!(
            statuses,
            vec![
                Some(HistoryMessageStatus::Failed),
                Some(HistoryMessageStatus::Unconfirmed),
            ]
        );
    }

    #[test]
    fn strict_error_reporting_and_paths() {
        let self_key = rep_hex("a2");
        let bob_key = rep_hex("b0");

        let classify = |text: &str| -> String {
            match parse_history(text) {
                Ok(_) => "read".to_string(),
                Err(e) => match e.kind {
                    HistoryErrorKind::Field => format!("field {}", e.path),
                    HistoryErrorKind::Newer => "newer".to_string(),
                    HistoryErrorKind::NotHistory => "notHistory".to_string(),
                },
            }
        };

        assert_eq!(classify("{"), "notHistory");
        assert_eq!(
            classify(&format!(
                r#"{{"format":"other","version":1,"radio":{{"key":"{self_key}"}}}}"#
            )),
            "notHistory"
        );
        assert_eq!(
            classify(&format!(
                r#"{{"format":"ommesh-history","version":2,"radio":{{"key":"{self_key}"}}}}"#
            )),
            "newer"
        );
        assert_eq!(
            classify(&format!(
                r#"{{"format":"ommesh-history","version":1,"radio":{{"key":"{self_key}"}}}}"#
            )),
            "read"
        );
        assert_eq!(
            classify(r#"{"format":"ommesh-history","version":1,"radio":{"key":"a2"}}"#),
            "field radio.key"
        );

        let one = format!(
            r#"{{"chat":{{"contact":"{bob_key}"}},"direction":"in","text":"hi","sentAt":"2026-09-28T14:00:00Z"}}"#
        );
        assert_eq!(
            classify(&format!(
                r#"{{"format":"ommesh-history","version":1,"radio":{{"key":"{self_key}"}},"messages":[{one}]}}"#
            )),
            "read"
        );
        assert_eq!(
            classify(&format!(
                r#"{{"format":"ommesh-history","version":1,"radio":{{"key":"{self_key}"}},"messages":[{one},{{"chat":{{"contact":"b0"}},"direction":"in","text":"hi","sentAt":"2026-09-28T14:00:00Z"}}]}}"#
            )),
            "field messages[1].chat.contact"
        );
        assert_eq!(
            classify(&format!(
                r#"{{"format":"ommesh-history","version":1,"radio":{{"key":"{self_key}"}},"messages":[{{"chat":{{"contact":"{bob_key}","channel":"{PUBLIC}"}},"direction":"in","text":"hi","sentAt":"2026-09-28T14:00:00Z"}}]}}"#
            )),
            "field messages[0].chat"
        );
        assert_eq!(
            classify(&format!(
                r#"{{"format":"ommesh-history","version":1,"radio":{{"key":"{self_key}"}},"messages":[{{"chat":{{"contact":"{bob_key}"}},"direction":"in","text":"hi","sentAt":"yesterday"}}]}}"#
            )),
            "field messages[0].sentAt"
        );
        assert_eq!(
            classify(&format!(
                r#"{{"format":"ommesh-history","version":1,"radio":{{"key":"{self_key}"}},"messages":[{{"chat":{{"contact":"{bob_key}"}},"direction":"in","text":"hi","sentAt":"2026-09-28T14:00:00Z","route":["b9","3a3a"]}}]}}"#
            )),
            "field messages[0].route"
        );

        // Unknown fields ignored and uppercase hex normalized to lowercase.
        let upper = self_key.to_ascii_uppercase();
        let parsed = parse_history(&format!(
            r#"{{"format":"ommesh-history","version":1,"radio":{{"key":"{upper}"}},"later":true}}"#
        ))
        .unwrap();
        assert_eq!(parsed.radio.key, self_key);
    }

    #[test]
    fn backup_wrapper_is_unwrapped() {
        let self_key = rep_hex("a2");
        let backup = format!(
            r#"{{"format":"ommesh-backup","version":1,"history":{{"format":"ommesh-history","version":1,"radio":{{"key":"{self_key}"}}}}}}"#
        );
        let file = read_history_or_backup(&backup).unwrap();
        assert_eq!(file.radio.key, self_key);
    }

    #[test]
    fn other_radio_and_quiet_nodes_and_author_lookup() {
        let self_key = rep_hex("a2");
        let other_key = rep_hex("ff");
        let bob_key = rep_hex("b0");

        let wrong_file = parse_history(&format!(
            r#"{{"format":"ommesh-history","version":1,"radio":{{"key":"{other_key}"}}}}"#
        ))
        .unwrap();
        let err = plan_import(
            &PlanImportSource::from_history_file(wrong_file),
            &sample_target(),
        )
        .unwrap_err();
        assert_eq!(
            err,
            PlanImportError::OtherRadio {
                radio_key: other_key,
            }
        );

        // Quiet heard node older than UNSAVED_KEEP_MS is counted in left.quiet_nodes.
        let old_heard = format_iso_utc(NOW - UNSAVED_KEEP_MS - 1000);
        let doc = format!(
            r#"{{
                "format": "ommesh-history",
                "version": 1,
                "radio": {{ "key": "{self_key}" }},
                "contacts": [
                    {{ "key": "{bob_key}", "name": "Bob", "on": "radio" }},
                    {{ "key": "{}", "name": "OldNode", "on": "heard", "lastHeard": "{old_heard}" }}
                ],
                "messages": [
                    {{ "chat": {{ "contact": "{bob_key}" }}, "direction": "in", "text": "ping", "sentAt": "2026-09-28T14:00:00Z" }}
                ]
            }}"#,
            rep_hex("d1")
        );
        let parsed = parse_history(&doc).unwrap();
        let plan = plan_import(
            &PlanImportSource::from_history_file(parsed),
            &sample_target(),
        )
        .unwrap();
        assert_eq!(plan.left.quiet_nodes, 1);
        assert!(plan.history.heard.is_empty());
        // Author looked up from contact prefix when `from` is omitted.
        assert_eq!(plan.history.messages[0].sender.as_deref(), Some("Bob"));
        assert_eq!(
            plan.history.messages[0].sender_prefix.as_deref(),
            Some(&bob_key[..12])
        );
    }

    #[test]
    fn file_name_sanitizes_and_uses_local_date() {
        // 2026-09-28T23:50:00Z in UTC (tz_offset_min = 0)
        let utc_ms = parse_iso_rfc3339_ms("2026-09-28T23:50:00Z").unwrap();
        assert_eq!(
            history_file_name("Node-21", utc_ms, 0),
            "ommesh-Node-21-2026-09-28.json"
        );
        assert_eq!(
            history_file_name("Дача / крыша: 2", utc_ms, 0),
            "ommesh-Дача-крыша-2-2026-09-28.json"
        );
        assert_eq!(
            history_file_name("...", utc_ms, 0),
            "ommesh-radio-2026-09-28.json"
        );
        // UTC+2 pushes 23:50Z to next calendar day 2026-09-29!
        assert_eq!(
            history_file_name("Node-21", utc_ms, 120),
            "ommesh-Node-21-2026-09-29.json"
        );
    }

    #[test]
    fn dedup_message_key_matches_session_semantics() {
        // Channel incoming uses sender name.
        assert_eq!(
            dedup_message_key("ch:0", "in", 100, Some("Alice"), Some("aabbcc"), "hi"),
            "ch:0\nin\n100\nAlice\nhi"
        );
        // Channel outgoing uses sender_prefix.
        assert_eq!(
            dedup_message_key("ch:0", "out", 100, Some("Me"), Some("a2a2a2a2a2a2"), "hi"),
            "ch:0\nout\n100\na2a2a2a2a2a2\nhi"
        );
        // Direct incoming uses sender_prefix.
        assert_eq!(
            dedup_message_key("c:b0b0", "in", 100, Some("Bob"), Some("b0b0b0b0b0b0"), "hi"),
            "c:b0b0\nin\n100\nb0b0b0b0b0b0\nhi"
        );
        // None becomes empty string (matches JS `[..., null, ...].join("\n")`).
        assert_eq!(
            dedup_message_key("ch:0", "in", 100, None, None, "hi"),
            "ch:0\nin\n100\n\nhi"
        );
    }
}
