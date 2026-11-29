//! Sans-IO MeshCore companion session state machine.
//!
//! Coordinates the handshake (`appStart` -> `deviceQuery` -> `setDeviceTime` ->
//! `getContacts` -> `getChannel` -> `syncNextMessage` -> `getBattAndStorage`),
//! incoming pushes (`MsgWaiting`, `SendConfirmed`, `NewAdvert`, `Advert`),
//! outgoing direct and channel messages, unread counters, and persistence
//! notifications. Zero I/O, zero threads, zero system clock.

use std::collections::{BTreeMap, HashMap};

use meshcore_protocol::{
    bytes::{from_hex, to_hex},
    codes::{PUB_KEY_PREFIX_SIZE, TXT_TYPE_PLAIN},
    commands,
    frames::{Contact, DeviceInfo, Frame, SelfInfo},
};
use serde::{Deserialize, Serialize};

use crate::client::{ClientConfig, ClientEffect, ClientError, FrameKind, MeshCoreClient, RequestId, RequestSpec};

pub fn contact_conversation(key_hex: &str) -> String {
    format!("c:{}", key_hex.to_ascii_lowercase())
}

pub fn channel_conversation(index: u8) -> String {
    format!("ch:{index}")
}

pub fn prefix_conversation(prefix_hex: &str) -> String {
    format!("p:{}", prefix_hex.to_ascii_lowercase())
}

fn is_empty_channel(name: &str, secret: &[u8]) -> bool {
    name.is_empty() && secret.iter().all(|&b| b == 0)
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub enum SessionStatus {
    Disconnected,
    Connecting,
    Syncing,
    Ready,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SelfInfoRecord {
    pub adv_type: u8,
    pub tx_power: i8,
    pub max_tx_power: i8,
    pub public_key: String,
    pub lat: f64,
    pub lon: f64,
    pub frequency_khz: u32,
    pub bandwidth_hz: u32,
    pub spreading_factor: u8,
    pub coding_rate: u8,
    pub name: String,
}

impl From<&SelfInfo> for SelfInfoRecord {
    fn from(info: &SelfInfo) -> Self {
        Self {
            adv_type: info.adv_type,
            tx_power: info.tx_power,
            max_tx_power: info.max_tx_power,
            public_key: to_hex(&info.public_key),
            lat: info.lat,
            lon: info.lon,
            frequency_khz: info.frequency_khz,
            bandwidth_hz: info.bandwidth_hz,
            spreading_factor: info.spreading_factor,
            coding_rate: info.coding_rate,
            name: info.name.clone(),
        }
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct BatteryInfo {
    pub battery_mv: u16,
    pub storage_used_kb: u32,
    pub storage_total_kb: u32,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ContactRecord {
    pub public_key: String,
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
}

impl From<&Contact> for ContactRecord {
    fn from(c: &Contact) -> Self {
        Self {
            public_key: to_hex(&c.public_key),
            kind: c.kind,
            flags: c.flags,
            out_path_len: c.out_path_len,
            out_path: to_hex(&c.out_path),
            name: c.name.clone(),
            last_advert: c.last_advert,
            lat: c.lat,
            lon: c.lon,
            last_mod: c.last_mod,
        }
    }
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ChannelRecord {
    pub index: u8,
    pub name: String,
    pub secret: String,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub enum MessageDirection {
    In,
    Out,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub enum MessageStatus {
    Sending,
    Sent,
    Delivered,
    Failed,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct MessageRecord {
    pub id: String,
    pub conversation: String,
    pub direction: MessageDirection,
    pub text: String,
    pub sender_name: Option<String>,
    pub timestamp: u32,
    pub received_at: i64,
    pub snr: Option<f64>,
    pub hops: Option<usize>,
    pub status: MessageStatus,
    pub ack_tag: Option<u32>,
    pub round_trip_ms: Option<u32>,
    pub error: Option<String>,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct LoginRecord {
    pub ok: bool,
    pub role: Option<u8>,
    pub at_ms: i64,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ConsoleEntryRecord {
    pub id: String,
    pub command: String,
    #[serde(default)]
    pub tag: String,
    pub reply: Option<String>,
    pub status: String,
    #[serde(default)]
    pub error: Option<String>,
    pub at_ms: i64,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct MetaSnapshot {
    pub status: SessionStatus,
    pub self_info: Option<SelfInfoRecord>,
    pub device_info: Option<DeviceInfo>,
    pub battery: Option<BatteryInfo>,
    pub contacts: Vec<ContactRecord>,
    pub channels: Vec<ChannelRecord>,
    pub unread: BTreeMap<String, u32>,
    pub focused: Option<String>,
    pub error: Option<String>,
    #[serde(default)]
    pub logins: BTreeMap<String, LoginRecord>,
    #[serde(default)]
    pub consoles: BTreeMap<String, Vec<ConsoleEntryRecord>>,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SessionSnapshot {
    pub status: SessionStatus,
    pub self_info: Option<SelfInfoRecord>,
    pub device_info: Option<DeviceInfo>,
    pub battery: Option<BatteryInfo>,
    pub contacts: Vec<ContactRecord>,
    pub channels: Vec<ChannelRecord>,
    pub messages: BTreeMap<String, Vec<MessageRecord>>,
    pub unread: BTreeMap<String, u32>,
    pub focused: Option<String>,
    pub error: Option<String>,
    #[serde(default)]
    pub logins: BTreeMap<String, LoginRecord>,
    #[serde(default)]
    pub consoles: BTreeMap<String, Vec<ConsoleEntryRecord>>,
}

impl Default for SessionSnapshot {
    fn default() -> Self {
        Self {
            status: SessionStatus::Disconnected,
            self_info: None,
            device_info: None,
            battery: None,
            contacts: Vec::new(),
            channels: Vec::new(),
            messages: BTreeMap::new(),
            unread: BTreeMap::new(),
            focused: None,
            error: None,
            logins: BTreeMap::new(),
            consoles: BTreeMap::new(),
        }
    }
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(tag = "effect", rename_all = "camelCase")]
pub enum SessionEffect {
    SendFrame { write_id: u64, bytes: Vec<u8> },
    SetTimer { timer_id: u64, millis: u64 },
    CancelTimer { timer_id: u64 },
    StateChanged,
    MetaChanged,
    PersistRequired,
    MessageAdded { message: MessageRecord },
    MessageUpdated { message: MessageRecord },
    ConversationCleared { conversation: String },
    UnreadChanged { conversation: String, count: u32 },
    Log { line: String },
}

#[derive(Clone, Debug)]
enum PendingOp {
    AppStart,
    DeviceQuery,
    SetTime,
    GetContacts,
    GetChannel(u8),
    SyncNextMessage,
    GetBattery,
    SendDirect { message_id: String, conversation: String },
    SendChannel { message_id: String, conversation: String },
    SendAdvert,
    SetAdvertName(String),
    SetRadioParams {
        frequency_khz: u32,
        bandwidth_hz: u32,
        spreading_factor: u8,
        coding_rate: u8,
    },
    SetTxPower(i8),
    SetAdvertLatLon { lat: f64, lon: f64 },
    ResetPath(String),
    RemoveContact(String),
    SetChannel { index: u8, name: String, secret_hex: String },
    Reboot,
    SendLogin { key: String },
    SendCli { key: String, entry_id: String },
    RunOwnCli { key: String, entry_id: String, tag: String },
}

const DEFAULT_APP_NAME: &str = "Ommesh";
const DEFAULT_MAX_CHANNELS: u8 = 8;
const CONSOLE_LIMIT: usize = 200;

pub struct MeshSession {
    app_name: String,
    client: Option<MeshCoreClient>,
    status: SessionStatus,
    self_info: Option<SelfInfoRecord>,
    device_info: Option<DeviceInfo>,
    battery: Option<BatteryInfo>,
    contacts: BTreeMap<String, ContactRecord>,
    channels: BTreeMap<u8, ChannelRecord>,
    messages: BTreeMap<String, Vec<MessageRecord>>,
    unread: BTreeMap<String, u32>,
    logins: BTreeMap<String, LoginRecord>,
    consoles: BTreeMap<String, Vec<ConsoleEntryRecord>>,
    focused: Option<String>,
    error: Option<String>,
    pending: HashMap<RequestId, PendingOp>,
    pending_acks: HashMap<u32, (String, String)>,
    timers: HashMap<u64, (RequestId, u64)>,
    timer_by_req_gen: HashMap<(RequestId, u64), u64>,
    next_timer_id: u64,
    next_msg_seq: u64,
    cli_tag: u8,
    draining_messages: bool,
    sync_channels_remaining: u8,
}

impl MeshSession {
    pub fn new(app_name: impl Into<String>) -> Self {
        Self {
            app_name: app_name.into(),
            client: None,
            status: SessionStatus::Disconnected,
            self_info: None,
            device_info: None,
            battery: None,
            contacts: BTreeMap::new(),
            channels: BTreeMap::new(),
            messages: BTreeMap::new(),
            unread: BTreeMap::new(),
            logins: BTreeMap::new(),
            consoles: BTreeMap::new(),
            focused: None,
            error: None,
            pending: HashMap::new(),
            pending_acks: HashMap::new(),
            timers: HashMap::new(),
            timer_by_req_gen: HashMap::new(),
            next_timer_id: 1,
            next_msg_seq: 1,
            cli_tag: 0x42,
            draining_messages: false,
            sync_channels_remaining: 0,
        }
    }

    pub fn restore_parts(
        &mut self,
        meta: MetaSnapshot,
        messages: BTreeMap<String, Vec<MessageRecord>>,
    ) {
        self.restore(SessionSnapshot {
            status: meta.status,
            self_info: meta.self_info,
            device_info: meta.device_info,
            battery: meta.battery,
            contacts: meta.contacts,
            channels: meta.channels,
            messages,
            unread: meta.unread,
            focused: meta.focused,
            error: meta.error,
            logins: meta.logins,
            consoles: meta.consoles,
        });
    }

    pub fn restore(&mut self, snapshot: SessionSnapshot) {
        self.self_info = snapshot.self_info;
        self.device_info = snapshot.device_info;
        self.battery = snapshot.battery;
        self.contacts.clear();
        for c in snapshot.contacts {
            self.contacts.insert(c.public_key.to_ascii_lowercase(), c);
        }
        self.channels.clear();
        for ch in snapshot.channels {
            self.channels.insert(ch.index, ch);
        }
        self.messages = snapshot.messages;
        self.pending_acks.clear();
        for (conv, list) in self.messages.iter_mut() {
            for msg in list.iter_mut() {
                if msg.status == MessageStatus::Sending {
                    msg.status = MessageStatus::Failed;
                    if msg.error.is_none() {
                        msg.error = Some("Interrupted before send completed".into());
                    }
                } else if msg.direction == MessageDirection::Out && msg.status == MessageStatus::Sent {
                    if let Some(tag) = msg.ack_tag {
                        self.pending_acks.insert(tag, (conv.clone(), msg.id.clone()));
                    }
                }
            }
        }
        self.unread = snapshot.unread;
        self.logins = snapshot.logins;
        self.consoles = snapshot.consoles;
        for list in self.consoles.values_mut() {
            for entry in list.iter_mut() {
                if entry.status == "queued" || entry.status == "waiting" {
                    entry.status = "timeout".into();
                }
            }
        }
        // On restart no conversation is open yet until the UI explicitly focuses one.
        self.focused = None;
        self.next_msg_seq = self
            .messages
            .values()
            .map(|v| v.len() as u64)
            .sum::<u64>()
            + 1;
    }

    pub fn meta_snapshot(&self) -> MetaSnapshot {
        let mut contacts: Vec<ContactRecord> = self.contacts.values().cloned().collect();
        contacts.sort_by(|a, b| b.last_advert.cmp(&a.last_advert).then_with(|| a.name.cmp(&b.name)));
        let channels: Vec<ChannelRecord> = self.channels.values().cloned().collect();
        MetaSnapshot {
            status: self.status,
            self_info: self.self_info.clone(),
            device_info: self.device_info.clone(),
            battery: self.battery,
            contacts,
            channels,
            unread: self.unread.clone(),
            focused: self.focused.clone(),
            error: self.error.clone(),
            logins: self.logins.clone(),
            consoles: self.consoles.clone(),
        }
    }

    pub fn messages_map(&self) -> &BTreeMap<String, Vec<MessageRecord>> {
        &self.messages
    }

    pub fn snapshot(&self) -> SessionSnapshot {
        let meta = self.meta_snapshot();
        SessionSnapshot {
            status: meta.status,
            self_info: meta.self_info,
            device_info: meta.device_info,
            battery: meta.battery,
            contacts: meta.contacts,
            channels: meta.channels,
            messages: self.messages.clone(),
            unread: meta.unread,
            focused: meta.focused,
            error: meta.error,
            logins: meta.logins,
            consoles: meta.consoles,
        }
    }

    pub fn status(&self) -> SessionStatus {
        self.status
    }

    pub fn connect(&mut self, now_ms: i64) -> Vec<SessionEffect> {
        let mut out = Vec::new();
        self.cancel_all_timers(&mut out);
        self.pending.clear();
        self.draining_messages = false;
        self.sync_channels_remaining = 0;
        self.error = None;
        self.status = SessionStatus::Connecting;

        let mut client = MeshCoreClient::new(now_ms, ClientConfig::default());
        let app_name = if self.app_name.is_empty() {
            DEFAULT_APP_NAME.to_string()
        } else {
            self.app_name.clone()
        };
        let (id, client_effects) = client.enqueue_app_start(&app_name);
        self.pending.insert(id, PendingOp::AppStart);
        self.client = Some(client);

        self.translate_client_effects(client_effects, now_ms, &mut out);
        out.push(SessionEffect::MetaChanged);
        out.push(SessionEffect::StateChanged);
        out
    }

    pub fn disconnect(&mut self, reason: Option<String>, now_ms: i64) -> Vec<SessionEffect> {
        let mut out = Vec::new();
        if let Some(mut client) = self.client.take() {
            let client_effects = client.on_close(reason.clone());
            self.translate_client_effects(client_effects, now_ms, &mut out);
        }
        self.cancel_all_timers(&mut out);
        self.pending.clear();
        self.draining_messages = false;
        self.sync_channels_remaining = 0;
        self.status = SessionStatus::Disconnected;
        if reason.is_some() {
            self.error = reason;
        }
        out.push(SessionEffect::MetaChanged);
        out.push(SessionEffect::StateChanged);
        out
    }

    pub fn on_frame(&mut self, bytes: &[u8], now_ms: i64) -> Vec<SessionEffect> {
        let mut out = Vec::new();
        let Some(client) = self.client.as_mut() else {
            return out;
        };
        let client_effects = client.on_frame(bytes, now_ms);
        self.translate_client_effects(client_effects, now_ms, &mut out);
        out
    }

    pub fn on_frames_batch(&mut self, frames: &[Vec<u8>], now_ms: i64) -> Vec<SessionEffect> {
        let mut out = Vec::with_capacity(frames.len() * 2);
        for frame in frames {
            let Some(client) = self.client.as_mut() else {
                break;
            };
            let client_effects = client.on_frame(frame, now_ms);
            self.translate_client_effects(client_effects, now_ms, &mut out);
        }
        out
    }

    pub fn on_write_done(
        &mut self,
        write_id: u64,
        ok: bool,
        error: Option<String>,
        now_ms: i64,
    ) -> Vec<SessionEffect> {
        let mut out = Vec::new();
        let Some(client) = self.client.as_mut() else {
            return out;
        };
        let client_effects = if ok {
            client.on_write_done(RequestId(write_id))
        } else {
            client.on_write_error(
                RequestId(write_id),
                error.unwrap_or_else(|| "write failed".into()),
            )
        };
        self.translate_client_effects(client_effects, now_ms, &mut out);
        out
    }

    pub fn on_timeout(&mut self, timer_id: u64, now_ms: i64) -> Vec<SessionEffect> {
        let mut out = Vec::new();
        let Some((req_id, generation)) = self.timers.remove(&timer_id) else {
            return out;
        };
        self.timer_by_req_gen.remove(&(req_id, generation));
        let Some(client) = self.client.as_mut() else {
            return out;
        };
        let client_effects = client.on_timeout(req_id, generation, now_ms);
        self.translate_client_effects(client_effects, now_ms, &mut out);
        out
    }

    pub fn focus(&mut self, conversation: Option<String>) -> Vec<SessionEffect> {
        let mut out = Vec::new();
        let changed = self.focused != conversation;
        self.focused = conversation.clone();
        let mut cleared_conv: Option<String> = None;
        if let Some(conv) = conversation {
            if self.unread.remove(&conv).is_some() {
                cleared_conv = Some(conv);
            }
        }
        if let Some(conv) = cleared_conv {
            out.push(SessionEffect::UnreadChanged {
                conversation: conv,
                count: 0,
            });
            out.push(SessionEffect::MetaChanged);
            out.push(SessionEffect::StateChanged);
        } else if changed {
            out.push(SessionEffect::MetaChanged);
            out.push(SessionEffect::StateChanged);
        }
        out
    }

    pub fn send_direct(
        &mut self,
        contact_pub_key_hex: &str,
        text: &str,
        now_ms: i64,
    ) -> Vec<SessionEffect> {
        let mut out = Vec::new();
        let trimmed = text.trim();
        if trimmed.is_empty() {
            return out;
        }
        let key_hex = contact_pub_key_hex.to_ascii_lowercase();
        let Ok(key_bytes) = from_hex(&key_hex) else {
            out.push(SessionEffect::Log {
                line: format!("send_direct: invalid hex key {key_hex}"),
            });
            return out;
        };
        if key_bytes.len() < PUB_KEY_PREFIX_SIZE {
            out.push(SessionEffect::Log {
                line: "send_direct: key shorter than 6 bytes".into(),
            });
            return out;
        }
        let timestamp = (now_ms / 1000).max(0) as u32;
        let cmd = match commands::send_text_message(
            &key_bytes[..PUB_KEY_PREFIX_SIZE],
            trimmed,
            TXT_TYPE_PLAIN,
            0,
            timestamp,
        ) {
            Ok(bytes) => bytes,
            Err(err) => {
                out.push(SessionEffect::Log {
                    line: format!("send_direct: {err}"),
                });
                return out;
            }
        };

        let conversation = contact_conversation(&key_hex);
        let msg_id = self.alloc_msg_id(now_ms);
        let sender_name = self.self_info.as_ref().map(|s| s.name.clone());
        let mut record = MessageRecord {
            id: msg_id.clone(),
            conversation: conversation.clone(),
            direction: MessageDirection::Out,
            text: trimmed.to_string(),
            sender_name,
            timestamp,
            received_at: now_ms,
            snr: None,
            hops: None,
            status: MessageStatus::Sending,
            ack_tag: None,
            round_trip_ms: None,
            error: None,
        };
        let has_client = self.client.is_some();
        if !has_client {
            record.status = MessageStatus::Failed;
            record.error = Some("Radio disconnected".into());
        }
        self.messages
            .entry(conversation.clone())
            .or_default()
            .push(record.clone());
        out.push(SessionEffect::MessageAdded { message: record });

        if let Some(client) = self.client.as_mut() {
            let (id, client_effects) = client.enqueue_send_text_message(cmd, now_ms);
            self.pending.insert(
                id,
                PendingOp::SendDirect {
                    message_id: msg_id,
                    conversation,
                },
            );
            self.translate_client_effects(client_effects, now_ms, &mut out);
        }

        out.push(SessionEffect::StateChanged);
        out
    }

    pub fn send_channel(
        &mut self,
        channel_index: u8,
        text: &str,
        now_ms: i64,
    ) -> Vec<SessionEffect> {
        let mut out = Vec::new();
        let trimmed = text.trim();
        if trimmed.is_empty() {
            return out;
        }
        let timestamp = (now_ms / 1000).max(0) as u32;
        let sender_name = self.self_info.as_ref().map(|s| s.name.clone());
        let cmd = match commands::send_channel_text_message(
            channel_index,
            trimmed,
            timestamp,
            sender_name.as_deref(),
        ) {
            Ok(bytes) => bytes,
            Err(err) => {
                out.push(SessionEffect::Log {
                    line: format!("send_channel: {err}"),
                });
                return out;
            }
        };

        let conversation = channel_conversation(channel_index);
        let msg_id = self.alloc_msg_id(now_ms);
        let mut record = MessageRecord {
            id: msg_id.clone(),
            conversation: conversation.clone(),
            direction: MessageDirection::Out,
            text: trimmed.to_string(),
            sender_name,
            timestamp,
            received_at: now_ms,
            snr: None,
            hops: None,
            status: MessageStatus::Sending,
            ack_tag: None,
            round_trip_ms: None,
            error: None,
        };
        let has_client = self.client.is_some();
        if !has_client {
            record.status = MessageStatus::Failed;
            record.error = Some("Radio disconnected".into());
        }
        self.messages
            .entry(conversation.clone())
            .or_default()
            .push(record.clone());
        out.push(SessionEffect::MessageAdded { message: record });

        if let Some(client) = self.client.as_mut() {
            let (id, client_effects) = client.enqueue(RequestSpec::ok("sendChannelTextMessage", cmd));
            self.pending.insert(
                id,
                PendingOp::SendChannel {
                    message_id: msg_id,
                    conversation,
                },
            );
            self.translate_client_effects(client_effects, now_ms, &mut out);
        }

        out.push(SessionEffect::StateChanged);
        out
    }

    pub fn send_advert(&mut self, flood: bool, now_ms: i64) -> Vec<SessionEffect> {
        let mut out = Vec::new();
        let Some(client) = self.client.as_mut() else {
            return out;
        };
        let (id, client_effects) = client.enqueue(RequestSpec::ok(
            "sendSelfAdvert",
            commands::send_self_advert(flood),
        ));
        self.pending.insert(id, PendingOp::SendAdvert);
        self.translate_client_effects(client_effects, now_ms, &mut out);
        out
    }

    pub fn refresh_battery(&mut self, now_ms: i64) -> Vec<SessionEffect> {
        let mut out = Vec::new();
        let Some(client) = self.client.as_mut() else {
            return out;
        };
        let (id, client_effects) = client.enqueue(RequestSpec::one(
            "getBattAndStorage",
            commands::get_batt_and_storage(),
            FrameKind::BattAndStorage,
        ));
        self.pending.insert(id, PendingOp::GetBattery);
        self.translate_client_effects(client_effects, now_ms, &mut out);
        out
    }

    pub fn set_advert_name(&mut self, name: &str, now_ms: i64) -> Vec<SessionEffect> {
        let mut out = Vec::new();
        let trimmed = name.trim();
        if trimmed.is_empty() {
            return out;
        }
        let Some(client) = self.client.as_mut() else {
            return out;
        };
        let (id, client_effects) = client.enqueue(RequestSpec::ok(
            "setAdvertName",
            commands::set_advert_name(trimmed),
        ));
        self.pending.insert(id, PendingOp::SetAdvertName(trimmed.to_string()));
        self.translate_client_effects(client_effects, now_ms, &mut out);
        out
    }

    pub fn set_radio_params(
        &mut self,
        frequency_khz: u32,
        bandwidth_hz: u32,
        spreading_factor: u8,
        coding_rate: u8,
        now_ms: i64,
    ) -> Vec<SessionEffect> {
        let mut out = Vec::new();
        let Some(client) = self.client.as_mut() else {
            return out;
        };
        let params = commands::RadioParams {
            frequency_khz: frequency_khz as f64,
            bandwidth_hz: bandwidth_hz as f64,
            spreading_factor,
            coding_rate,
            repeat: None,
        };
        let (id, client_effects) = client.enqueue(RequestSpec::ok(
            "setRadioParams",
            commands::set_radio_params(&params),
        ));
        self.pending.insert(
            id,
            PendingOp::SetRadioParams {
                frequency_khz,
                bandwidth_hz,
                spreading_factor,
                coding_rate,
            },
        );
        self.translate_client_effects(client_effects, now_ms, &mut out);
        out
    }

    pub fn set_tx_power(&mut self, dbm: i8, now_ms: i64) -> Vec<SessionEffect> {
        let mut out = Vec::new();
        let Some(client) = self.client.as_mut() else {
            return out;
        };
        let (id, client_effects) = client.enqueue(RequestSpec::ok(
            "setRadioTxPower",
            commands::set_radio_tx_power(dbm),
        ));
        self.pending.insert(id, PendingOp::SetTxPower(dbm));
        self.translate_client_effects(client_effects, now_ms, &mut out);
        out
    }

    pub fn set_advert_lat_lon(&mut self, lat: f64, lon: f64, now_ms: i64) -> Vec<SessionEffect> {
        let mut out = Vec::new();
        let Some(client) = self.client.as_mut() else {
            return out;
        };
        let (id, client_effects) = client.enqueue(RequestSpec::ok(
            "setAdvertLatLon",
            commands::set_advert_lat_lon(lat, lon),
        ));
        self.pending.insert(id, PendingOp::SetAdvertLatLon { lat, lon });
        self.translate_client_effects(client_effects, now_ms, &mut out);
        out
    }

    pub fn reset_contact_path(&mut self, public_key_hex: &str, now_ms: i64) -> Vec<SessionEffect> {
        let mut out = Vec::new();
        let Ok(key_bytes) = from_hex(public_key_hex) else {
            return out;
        };
        let Ok(cmd) = commands::reset_path(&key_bytes) else {
            return out;
        };
        let Some(client) = self.client.as_mut() else {
            return out;
        };
        let (id, client_effects) = client.enqueue(RequestSpec::ok("resetPath", cmd));
        self.pending
            .insert(id, PendingOp::ResetPath(public_key_hex.to_ascii_lowercase()));
        self.translate_client_effects(client_effects, now_ms, &mut out);
        out
    }

    pub fn remove_contact(&mut self, public_key_hex: &str, now_ms: i64) -> Vec<SessionEffect> {
        let mut out = Vec::new();
        let Ok(key_bytes) = from_hex(public_key_hex) else {
            return out;
        };
        let Ok(cmd) = commands::remove_contact(&key_bytes) else {
            return out;
        };
        let Some(client) = self.client.as_mut() else {
            return out;
        };
        let (id, client_effects) = client.enqueue(RequestSpec::ok("removeContact", cmd));
        self.pending
            .insert(id, PendingOp::RemoveContact(public_key_hex.to_ascii_lowercase()));
        self.translate_client_effects(client_effects, now_ms, &mut out);
        out
    }

    pub fn set_channel(
        &mut self,
        index: u8,
        name: &str,
        secret_hex: Option<&str>,
        now_ms: i64,
    ) -> Vec<SessionEffect> {
        let mut out = Vec::new();
        let trimmed = name.trim();
        let secret: [u8; 16] = if let Some(hex_str) = secret_hex.filter(|s| !s.trim().is_empty()) {
            let Ok(bytes) = from_hex(hex_str.trim()) else {
                return out;
            };
            if bytes.len() != 16 {
                return out;
            }
            let mut arr = [0u8; 16];
            arr.copy_from_slice(&bytes);
            arr
        } else if trimmed.is_empty() {
            [0u8; 16]
        } else {
            meshcore_protocol::group::hashtag_secret(trimmed)
        };
        let Ok(cmd) = commands::set_channel(index, trimmed, &secret) else {
            return out;
        };
        let Some(client) = self.client.as_mut() else {
            return out;
        };
        let (id, client_effects) = client.enqueue(RequestSpec::ok("setChannel", cmd));
        self.pending.insert(
            id,
            PendingOp::SetChannel {
                index,
                name: trimmed.to_string(),
                secret_hex: to_hex(&secret),
            },
        );
        self.translate_client_effects(client_effects, now_ms, &mut out);
        out
    }

    pub fn reboot_radio(&mut self, now_ms: i64) -> Vec<SessionEffect> {
        let mut out = Vec::new();
        let Some(client) = self.client.as_mut() else {
            return out;
        };
        let (id, client_effects) = client.enqueue(RequestSpec::ok("reboot", commands::reboot()));
        self.pending.insert(id, PendingOp::Reboot);
        self.translate_client_effects(client_effects, now_ms, &mut out);
        out
    }

    pub fn delete_conversation(&mut self, conversation: &str) -> Vec<SessionEffect> {
        let mut out = Vec::new();
        let removed_msgs = self.messages.remove(conversation).is_some();
        let removed_unread = self.unread.remove(conversation).is_some();
        if removed_msgs {
            self.pending_acks.retain(|_, (conv, _)| conv != conversation);
            out.push(SessionEffect::ConversationCleared {
                conversation: conversation.to_string(),
            });
        }
        if removed_unread {
            out.push(SessionEffect::UnreadChanged {
                conversation: conversation.to_string(),
                count: 0,
            });
            out.push(SessionEffect::MetaChanged);
        }
        if removed_msgs || removed_unread {
            out.push(SessionEffect::StateChanged);
        }
        out
    }

    pub fn send_login(
        &mut self,
        public_key_hex: &str,
        password: &str,
        now_ms: i64,
    ) -> Vec<SessionEffect> {
        let mut out = Vec::new();
        let key_hex = public_key_hex.to_ascii_lowercase();
        let Ok(key_bytes) = from_hex(&key_hex) else {
            return out;
        };
        let Ok(cmd) = commands::send_login(&key_bytes, password) else {
            return out;
        };
        let Some(client) = self.client.as_mut() else {
            return out;
        };
        let (id, client_effects) = client.enqueue(RequestSpec::one("sendLogin", cmd, FrameKind::Sent));
        self.pending.insert(id, PendingOp::SendLogin { key: key_hex });
        self.translate_client_effects(client_effects, now_ms, &mut out);
        out
    }

    pub fn send_cli(
        &mut self,
        public_key_hex: &str,
        command: &str,
        now_ms: i64,
    ) -> Vec<SessionEffect> {
        let mut out = Vec::new();
        let prepared = prepare_cli_command(command);
        if prepared.is_empty() {
            return out;
        }
        let key_hex = public_key_hex.to_ascii_lowercase();
        let Ok(key_bytes) = from_hex(&key_hex) else {
            return out;
        };
        if key_bytes.len() < PUB_KEY_PREFIX_SIZE {
            return out;
        }
        let tag = self.alloc_cli_tag();
        let wire_cmd = format!("{tag}|{prepared}");
        let timestamp = (now_ms / 1000).max(0) as u32;
        let Ok(cmd) = commands::send_cli_command(&key_bytes[..PUB_KEY_PREFIX_SIZE], &wire_cmd, timestamp) else {
            return out;
        };
        let entry_id = self.alloc_msg_id(now_ms);
        let display_cmd = mask_cli_command(&prepared);
        let list = self.consoles.entry(key_hex.clone()).or_default();
        if list.len() >= CONSOLE_LIMIT {
            let drop_n = list.len() - CONSOLE_LIMIT + 1;
            list.drain(0..drop_n);
        }
        list.push(ConsoleEntryRecord {
            id: entry_id.clone(),
            command: display_cmd,
            tag: tag.clone(),
            reply: None,
            status: if self.client.is_some() { "waiting" } else { "failed" }.into(),
            error: if self.client.is_some() { None } else { Some("Не подключено".into()) },
            at_ms: now_ms,
        });
        if let Some(client) = self.client.as_mut() {
            let (id, client_effects) = client.enqueue(RequestSpec::one("sendCli", cmd, FrameKind::Sent));
            self.pending.insert(id, PendingOp::SendCli { key: key_hex, entry_id });
            self.translate_client_effects(client_effects, now_ms, &mut out);
        }
        out.push(SessionEffect::PersistRequired);
        out.push(SessionEffect::MetaChanged);
        out.push(SessionEffect::StateChanged);
        out
    }

    pub fn run_own_cli(
        &mut self,
        command: &str,
        now_ms: i64,
    ) -> Vec<SessionEffect> {
        let mut out = Vec::new();
        let prepared = prepare_cli_command(command);
        if prepared.is_empty() {
            return out;
        }
        let Some(self_key) = self.self_info.as_ref().map(|s| s.public_key.to_ascii_lowercase()) else {
            return out;
        };
        let tag = self.alloc_cli_tag();
        let wire_cmd = format!("{tag}|{prepared}");
        let cmd_bytes = commands::run_cli_command(&wire_cmd);
        let entry_id = self.alloc_msg_id(now_ms);
        let display_cmd = mask_cli_command(&prepared);
        let list = self.consoles.entry(self_key.clone()).or_default();
        if list.len() >= CONSOLE_LIMIT {
            let drop_n = list.len() - CONSOLE_LIMIT + 1;
            list.drain(0..drop_n);
        }
        list.push(ConsoleEntryRecord {
            id: entry_id.clone(),
            command: display_cmd,
            tag: tag.clone(),
            reply: None,
            status: if self.client.is_some() { "waiting" } else { "failed" }.into(),
            error: if self.client.is_some() { None } else { Some("Не подключено".into()) },
            at_ms: now_ms,
        });
        if let Some(client) = self.client.as_mut() {
            let (id, client_effects) = client.enqueue(RequestSpec::one(
                "runCliCommand",
                cmd_bytes,
                FrameKind::CliReply,
            ));
            self.pending.insert(
                id,
                PendingOp::RunOwnCli {
                    key: self_key,
                    entry_id,
                    tag,
                },
            );
            self.translate_client_effects(client_effects, now_ms, &mut out);
        }
        out.push(SessionEffect::PersistRequired);
        out.push(SessionEffect::MetaChanged);
        out.push(SessionEffect::StateChanged);
        out
    }

    pub fn clear_console(&mut self, public_key_hex: &str) -> Vec<SessionEffect> {
        let key_hex = public_key_hex.to_ascii_lowercase();
        if self.consoles.remove(&key_hex).is_some() {
            vec![
                SessionEffect::PersistRequired,
                SessionEffect::MetaChanged,
                SessionEffect::StateChanged,
            ]
        } else {
            Vec::new()
        }
    }

    // ---- internals ----

    fn alloc_msg_id(&mut self, now_ms: i64) -> String {
        let seq = self.next_msg_seq;
        self.next_msg_seq += 1;
        format!("m-{now_ms}-{seq}")
    }

    fn alloc_cli_tag(&mut self) -> String {
        let t = self.cli_tag;
        self.cli_tag = self.cli_tag.wrapping_add(1);
        format!("{t:02x}")
    }

    fn cancel_all_timers(&mut self, out: &mut Vec<SessionEffect>) {
        let ids: Vec<u64> = self.timers.keys().copied().collect();
        self.timers.clear();
        self.timer_by_req_gen.clear();
        for timer_id in ids {
            out.push(SessionEffect::CancelTimer { timer_id });
        }
    }

    fn translate_client_effects(
        &mut self,
        effects: Vec<ClientEffect>,
        now_ms: i64,
        out: &mut Vec<SessionEffect>,
    ) {
        let mut dirty = false;
        let mut persist = false;
        for effect in effects {
            match effect {
                ClientEffect::SendFrame { id, bytes } => {
                    out.push(SessionEffect::SendFrame {
                        write_id: id.0,
                        bytes,
                    });
                }
                ClientEffect::SetTimer {
                    id,
                    generation,
                    millis,
                } => {
                    let timer_id = self.next_timer_id;
                    self.next_timer_id += 1;
                    self.timers.insert(timer_id, (id, generation));
                    self.timer_by_req_gen.insert((id, generation), timer_id);
                    out.push(SessionEffect::SetTimer { timer_id, millis });
                }
                ClientEffect::CancelTimer { id, generation } => {
                    if let Some(timer_id) = self.timer_by_req_gen.remove(&(id, generation)) {
                        self.timers.remove(&timer_id);
                        out.push(SessionEffect::CancelTimer { timer_id });
                    }
                }
                ClientEffect::Push { frame } => {
                    let (d, p) = self.handle_push(frame, now_ms, out);
                    dirty |= d;
                    persist |= p;
                }
                ClientEffect::Stray { .. } => {}
                ClientEffect::Refused { command, code } => {
                    out.push(SessionEffect::Log {
                        line: format!("radio refused {command} (code {code})"),
                    });
                }
                ClientEffect::Completed { id, frames } => {
                    if let Some(op) = self.pending.remove(&id) {
                        let (d, p) = self.handle_completed(op, frames, now_ms, out);
                        dirty |= d;
                        persist |= p;
                    }
                }
                ClientEffect::Failed { id, error } => {
                    if let Some(op) = self.pending.remove(&id) {
                        let (d, p) = self.handle_failed(op, error, now_ms, out);
                        dirty |= d;
                        persist |= p;
                    }
                }
                ClientEffect::Closed { reason } => {
                    if self.status != SessionStatus::Disconnected {
                        self.status = SessionStatus::Disconnected;
                        if reason.is_some() {
                            self.error = reason;
                        }
                        dirty = true;
                    }
                }
            }
        }
        if persist {
            out.push(SessionEffect::PersistRequired);
        }
        if dirty {
            out.push(SessionEffect::MetaChanged);
            out.push(SessionEffect::StateChanged);
        }
    }

    fn handle_completed(
        &mut self,
        op: PendingOp,
        frames: Vec<Frame>,
        now_ms: i64,
        out: &mut Vec<SessionEffect>,
    ) -> (bool, bool) {
        match op {
            PendingOp::AppStart => {
                if let Some(Frame::SelfInfo { info }) = frames.into_iter().next() {
                    self.self_info = Some(SelfInfoRecord::from(&info));
                    self.status = SessionStatus::Syncing;
                    self.enqueue_after_app_start(now_ms, out);
                    return (true, true);
                }
                (false, false)
            }
            PendingOp::DeviceQuery => {
                if let Some(Frame::DeviceInfo { info }) = frames.into_iter().next() {
                    let max_channels = info.max_channels.clamp(1, 32);
                    self.device_info = Some(info);
                    self.enqueue_channels_and_sync(max_channels, now_ms, out);
                    return (true, true);
                }
                (false, false)
            }
            PendingOp::SetTime => (false, false),
            PendingOp::GetContacts => {
                let mut changed = false;
                for frame in frames {
                    if let Frame::Contact { contact } = frame {
                        let rec = ContactRecord::from(&contact);
                        self.upsert_contact(rec, out);
                        changed = true;
                    }
                }
                (changed, changed)
            }
            PendingOp::GetChannel(idx) => {
                let mut changed = false;
                if let Some(Frame::ChannelInfo { index, name, secret }) = frames.into_iter().next() {
                    if is_empty_channel(&name, &secret) {
                        if self.channels.remove(&index).is_some() {
                            changed = true;
                        }
                    } else {
                        self.channels.insert(
                            index,
                            ChannelRecord {
                                index,
                                name,
                                secret: to_hex(&secret),
                            },
                        );
                        changed = true;
                    }
                } else if self.channels.remove(&idx).is_some() {
                    changed = true;
                }
                if self.sync_channels_remaining > 0 {
                    self.sync_channels_remaining -= 1;
                    if self.sync_channels_remaining == 0 && self.status == SessionStatus::Syncing {
                        self.status = SessionStatus::Ready;
                        changed = true;
                    }
                }
                (changed, changed)
            }
            PendingOp::SyncNextMessage => {
                let Some(frame) = frames.into_iter().next() else {
                    self.draining_messages = false;
                    return (false, false);
                };
                match frame {
                    Frame::NoMoreMessages => {
                        self.draining_messages = false;
                        if self.status == SessionStatus::Syncing && self.sync_channels_remaining == 0 {
                            self.status = SessionStatus::Ready;
                            return (true, false);
                        }
                        (false, false)
                    }
                    Frame::ContactMessage {
                        txt_type,
                        snr,
                        sender_prefix,
                        path_len,
                        timestamp,
                        text,
                        ..
                    } => {
                        if txt_type == meshcore_protocol::codes::TXT_TYPE_CLI_DATA {
                            self.ingest_cli_reply(sender_prefix, text, now_ms);
                            self.enqueue_sync_next(now_ms, out);
                            (true, true)
                        } else {
                            self.ingest_contact_message(sender_prefix, text, timestamp, snr, path_len, now_ms, out);
                            self.enqueue_sync_next(now_ms, out);
                            out.push(SessionEffect::StateChanged);
                            (false, false)
                        }
                    }
                    Frame::ChannelMessage {
                        snr,
                        channel_index,
                        path_len,
                        timestamp,
                        text,
                        ..
                    } => {
                        self.ingest_channel_message(channel_index, text, timestamp, snr, path_len, now_ms, out);
                        self.enqueue_sync_next(now_ms, out);
                        out.push(SessionEffect::StateChanged);
                        (false, false)
                    }
                    _ => {
                        self.enqueue_sync_next(now_ms, out);
                        (false, false)
                    }
                }
            }
            PendingOp::GetBattery => {
                if let Some(Frame::BattAndStorage {
                    battery_mv,
                    storage_used_kb,
                    storage_total_kb,
                }) = frames.into_iter().next()
                {
                    self.battery = Some(BatteryInfo {
                        battery_mv,
                        storage_used_kb,
                        storage_total_kb,
                    });
                    return (true, true);
                }
                (false, false)
            }
            PendingOp::SendDirect {
                message_id,
                conversation,
            } => {
                if let Some(Frame::Sent { ack_tag, .. }) = frames.into_iter().next() {
                    if let Some(list) = self.messages.get_mut(&conversation) {
                        if let Some(msg) = list.iter_mut().rev().find(|m| m.id == message_id) {
                            msg.status = MessageStatus::Sent;
                            msg.ack_tag = Some(ack_tag);
                            let updated = msg.clone();
                            self.pending_acks.insert(ack_tag, (conversation, message_id));
                            out.push(SessionEffect::MessageUpdated { message: updated });
                            out.push(SessionEffect::StateChanged);
                            return (false, false);
                        }
                    }
                }
                (false, false)
            }
            PendingOp::SendChannel {
                message_id,
                conversation,
            } => {
                if let Some(list) = self.messages.get_mut(&conversation) {
                    if let Some(msg) = list.iter_mut().rev().find(|m| m.id == message_id) {
                        msg.status = MessageStatus::Sent;
                        let updated = msg.clone();
                        out.push(SessionEffect::MessageUpdated { message: updated });
                        out.push(SessionEffect::StateChanged);
                        return (false, false);
                    }
                }
                (false, false)
            }
            PendingOp::SendAdvert => {
                out.push(SessionEffect::Log {
                    line: "advert sent".into(),
                });
                (false, false)
            }
            PendingOp::SetAdvertName(name) => {
                if let Some(info) = self.self_info.as_mut() {
                    info.name = name.clone();
                }
                out.push(SessionEffect::Log {
                    line: format!("node name updated: {name}"),
                });
                (true, true)
            }
            PendingOp::SetRadioParams {
                frequency_khz,
                bandwidth_hz,
                spreading_factor,
                coding_rate,
            } => {
                if let Some(info) = self.self_info.as_mut() {
                    info.frequency_khz = frequency_khz;
                    info.bandwidth_hz = bandwidth_hz;
                    info.spreading_factor = spreading_factor;
                    info.coding_rate = coding_rate;
                }
                out.push(SessionEffect::Log {
                    line: format!("radio params updated: {frequency_khz} kHz SF{spreading_factor}"),
                });
                (true, true)
            }
            PendingOp::SetTxPower(dbm) => {
                if let Some(info) = self.self_info.as_mut() {
                    info.tx_power = dbm;
                }
                out.push(SessionEffect::Log {
                    line: format!("tx power updated: {dbm} dBm"),
                });
                (true, true)
            }
            PendingOp::SetAdvertLatLon { lat, lon } => {
                if let Some(info) = self.self_info.as_mut() {
                    info.lat = lat;
                    info.lon = lon;
                }
                out.push(SessionEffect::Log {
                    line: format!("position updated: {lat:.4}, {lon:.4}"),
                });
                (true, true)
            }
            PendingOp::ResetPath(key) => {
                if let Some(contact) = self.contacts.get_mut(&key) {
                    contact.out_path_len = 0xFF;
                    contact.out_path.clear();
                }
                out.push(SessionEffect::Log {
                    line: format!("route reset for {}", &key[..key.len().min(8)]),
                });
                (true, true)
            }
            PendingOp::RemoveContact(key) => {
                self.contacts.remove(&key);
                let conv = contact_conversation(&key);
                if self.messages.remove(&conv).is_some() {
                    self.pending_acks.retain(|_, (c, _)| c != &conv);
                    out.push(SessionEffect::ConversationCleared {
                        conversation: conv.clone(),
                    });
                }
                if self.unread.remove(&conv).is_some() {
                    out.push(SessionEffect::UnreadChanged {
                        conversation: conv,
                        count: 0,
                    });
                }
                out.push(SessionEffect::Log {
                    line: format!("contact removed: {}", &key[..key.len().min(8)]),
                });
                (true, true)
            }
            PendingOp::SetChannel {
                index,
                name,
                secret_hex,
            } => {
                if name.is_empty() && secret_hex.chars().all(|c| c == '0') {
                    self.channels.remove(&index);
                    out.push(SessionEffect::Log {
                        line: format!("channel #{index} cleared"),
                    });
                } else {
                    self.channels.insert(
                        index,
                        ChannelRecord {
                            index,
                            name: name.clone(),
                            secret: secret_hex,
                        },
                    );
                    out.push(SessionEffect::Log {
                        line: format!("channel #{index} saved: {name}"),
                    });
                }
                (true, true)
            }
            PendingOp::Reboot => {
                out.push(SessionEffect::Log {
                    line: "radio reboot sent".into(),
                });
                (false, false)
            }
            PendingOp::SendLogin { key } => {
                out.push(SessionEffect::Log {
                    line: format!("login sent to {}", &key[..key.len().min(8)]),
                });
                (false, false)
            }
            PendingOp::SendCli { .. } => (false, false),
            PendingOp::RunOwnCli { key, entry_id, tag } => {
                if let Some(Frame::CliReply { text }) = frames.into_iter().next() {
                    let prefix = format!("{tag}|");
                    let clean = text.strip_prefix(&prefix).unwrap_or(&text).to_string();
                    if let Some(list) = self.consoles.get_mut(&key) {
                        if let Some(entry) = list.iter_mut().rev().find(|e| e.id == entry_id) {
                            let masked = entry.command.contains("••");
                            entry.reply = Some(if masked { mask_cli_reply(&clean) } else { clean });
                            entry.status = "done".into();
                            entry.error = None;
                            return (true, true);
                        }
                    }
                }
                (false, false)
            }
        }
    }

    fn handle_failed(
        &mut self,
        op: PendingOp,
        error: ClientError,
        now_ms: i64,
        out: &mut Vec<SessionEffect>,
    ) -> (bool, bool) {
        let is_timeout = matches!(error, ClientError::Timeout { .. });
        let msg = error.to_string();
        match op {
            PendingOp::AppStart => {
                self.status = SessionStatus::Disconnected;
                self.error = Some(msg);
                (true, false)
            }
            PendingOp::DeviceQuery => {
                // Older firmware may not answer deviceQuery; continue syncing with default channels.
                self.enqueue_channels_and_sync(DEFAULT_MAX_CHANNELS, now_ms, out);
                (false, false)
            }
            PendingOp::GetChannel(_) => {
                if self.sync_channels_remaining > 0 {
                    self.sync_channels_remaining -= 1;
                    if self.sync_channels_remaining == 0 && self.status == SessionStatus::Syncing {
                        self.status = SessionStatus::Ready;
                        return (true, false);
                    }
                }
                (false, false)
            }
            PendingOp::SyncNextMessage => {
                self.draining_messages = false;
                (false, false)
            }
            PendingOp::SendDirect {
                message_id,
                conversation,
            }
            | PendingOp::SendChannel {
                message_id,
                conversation,
            } => {
                if let Some(updated) = self.mark_message_failed(&conversation, &message_id, msg) {
                    out.push(SessionEffect::MessageUpdated { message: updated });
                    out.push(SessionEffect::StateChanged);
                }
                (false, false)
            }
            PendingOp::SendCli { key, entry_id, .. }
            | PendingOp::RunOwnCli { key, entry_id, .. } => {
                if let Some(list) = self.consoles.get_mut(&key) {
                    if let Some(entry) = list.iter_mut().rev().find(|e| e.id == entry_id) {
                        entry.status = if is_timeout { "timeout" } else { "failed" }.into();
                        entry.error = if is_timeout { None } else { Some(msg) };
                        return (true, true);
                    }
                }
                (false, false)
            }
            _ => {
                out.push(SessionEffect::Log {
                    line: format!("command failed: {msg}"),
                });
                (false, false)
            }
        }
    }

    fn handle_push(
        &mut self,
        frame: Frame,
        now_ms: i64,
        out: &mut Vec<SessionEffect>,
    ) -> (bool, bool) {
        match frame {
            Frame::MsgWaiting => {
                // During Connecting, handshake hasn't queued GetContacts yet;
                // enqueue_channels_and_sync will drain all waiting messages once contacts are synced.
                if self.status != SessionStatus::Connecting && !self.draining_messages {
                    self.draining_messages = true;
                    self.enqueue_sync_next(now_ms, out);
                }
                (false, false)
            }
            Frame::SendConfirmed {
                ack_tag,
                round_trip_ms,
            } => {
                if let Some((conv, msg_id)) = self.pending_acks.remove(&ack_tag) {
                    if let Some(list) = self.messages.get_mut(&conv) {
                        if let Some(msg) = list.iter_mut().rev().find(|m| m.id == msg_id) {
                            msg.status = MessageStatus::Delivered;
                            msg.round_trip_ms = Some(round_trip_ms);
                            let updated = msg.clone();
                            out.push(SessionEffect::MessageUpdated { message: updated });
                            out.push(SessionEffect::StateChanged);
                            return (false, false);
                        }
                    }
                }
                for list in self.messages.values_mut() {
                    if let Some(msg) = list
                        .iter_mut()
                        .rev()
                        .take(64)
                        .find(|m| m.direction == MessageDirection::Out && m.ack_tag == Some(ack_tag))
                    {
                        msg.status = MessageStatus::Delivered;
                        msg.round_trip_ms = Some(round_trip_ms);
                        let updated = msg.clone();
                        out.push(SessionEffect::MessageUpdated { message: updated });
                        out.push(SessionEffect::StateChanged);
                        return (false, false);
                    }
                }
                (false, false)
            }
            Frame::NewAdvert { contact } => {
                let rec = ContactRecord::from(&contact);
                self.upsert_contact(rec, out);
                (true, true)
            }
            Frame::Advert { public_key } | Frame::PathUpdated { public_key } => {
                if let Some(client) = self.client.as_mut() {
                    let (id, effs) = client.enqueue_get_contact_by_key(public_key);
                    self.pending.insert(id, PendingOp::GetContacts);
                    self.translate_client_effects(effs, now_ms, out);
                }
                (false, false)
            }
            Frame::LoginSuccess {
                admin_flag,
                prefix,
                permissions,
                ..
            } => {
                let p_hex = to_hex(&prefix);
                let target_key = self
                    .contacts
                    .keys()
                    .find(|k| k.starts_with(&p_hex))
                    .cloned()
                    .unwrap_or(p_hex);
                let role = permissions.or(Some(if admin_flag != 0 { 3 } else { 0 }));
                self.logins.insert(
                    target_key,
                    LoginRecord {
                        ok: true,
                        role,
                        at_ms: now_ms,
                    },
                );
                (true, true)
            }
            Frame::LoginFail { prefix } => {
                let p_hex = to_hex(&prefix);
                let target_key = self
                    .contacts
                    .keys()
                    .find(|k| k.starts_with(&p_hex))
                    .cloned()
                    .unwrap_or(p_hex);
                self.logins.insert(
                    target_key,
                    LoginRecord {
                        ok: false,
                        role: None,
                        at_ms: now_ms,
                    },
                );
                (true, true)
            }
            _ => (false, false),
        }
    }

    fn enqueue_after_app_start(&mut self, now_ms: i64, out: &mut Vec<SessionEffect>) {
        let Some(client) = self.client.as_mut() else {
            return;
        };
        let mut all = Vec::new();
        let (q_id, eff) = client.enqueue_device_query();
        self.pending.insert(q_id, PendingOp::DeviceQuery);
        all.extend(eff);

        let unix_secs = (now_ms / 1000).max(0) as u32;
        if unix_secs > 1_700_000_000 {
            let (t_id, eff) = client.enqueue(RequestSpec::ok(
                "setDeviceTime",
                commands::set_device_time(unix_secs),
            ));
            self.pending.insert(t_id, PendingOp::SetTime);
            all.extend(eff);
        }

        let (c_id, eff) = client.enqueue_get_contacts(None);
        self.pending.insert(c_id, PendingOp::GetContacts);
        all.extend(eff);

        let (b_id, eff) = client.enqueue(RequestSpec::one(
            "getBattAndStorage",
            commands::get_batt_and_storage(),
            FrameKind::BattAndStorage,
        ));
        self.pending.insert(b_id, PendingOp::GetBattery);
        all.extend(eff);

        self.translate_client_effects(all, now_ms, out);
    }

    fn enqueue_channels_and_sync(
        &mut self,
        max_channels: u8,
        now_ms: i64,
        out: &mut Vec<SessionEffect>,
    ) {
        let Some(client) = self.client.as_mut() else {
            return;
        };
        let mut all = Vec::new();
        self.sync_channels_remaining = max_channels;
        for idx in 0..max_channels {
            let (id, eff) = client.enqueue_get_channel(idx);
            self.pending.insert(id, PendingOp::GetChannel(idx));
            all.extend(eff);
        }
        if !self.draining_messages {
            self.draining_messages = true;
            let (id, eff) = client.enqueue_sync_next_message();
            self.pending.insert(id, PendingOp::SyncNextMessage);
            all.extend(eff);
        }
        self.translate_client_effects(all, now_ms, out);
    }

    fn enqueue_sync_next(&mut self, now_ms: i64, out: &mut Vec<SessionEffect>) {
        let Some(client) = self.client.as_mut() else {
            return;
        };
        let (id, eff) = client.enqueue_sync_next_message();
        self.pending.insert(id, PendingOp::SyncNextMessage);
        self.translate_client_effects(eff, now_ms, out);
    }

    fn ingest_cli_reply(&mut self, sender_prefix: Vec<u8>, text: String, now_ms: i64) {
        let prefix_hex = to_hex(&sender_prefix);
        let key = self
            .contacts
            .keys()
            .find(|k| k.starts_with(&prefix_hex))
            .cloned()
            .unwrap_or(prefix_hex);
        let (reply_tag, body) = split_cli_tag(&text);
        let next_id = self.alloc_msg_id(now_ms);
        let list = self.consoles.entry(key).or_default();
        let matched = if let Some(ref rt) = reply_tag {
            list.iter_mut()
                .rev()
                .find(|e| e.tag.eq_ignore_ascii_case(rt) && e.status != "done")
        } else {
            list.iter_mut().rev().find(|e| e.status == "waiting")
        };
        if let Some(entry) = matched {
            let masked = entry.command.contains("••");
            entry.reply = Some(if masked { mask_cli_reply(body) } else { body.to_string() });
            entry.status = "done".into();
            entry.error = None;
        } else {
            if list.len() >= CONSOLE_LIMIT {
                let drop_n = list.len() - CONSOLE_LIMIT + 1;
                list.drain(0..drop_n);
            }
            list.push(ConsoleEntryRecord {
                id: next_id,
                command: String::new(),
                tag: reply_tag.unwrap_or_default(),
                reply: Some(body.to_string()),
                status: "done".into(),
                error: None,
                at_ms: now_ms,
            });
        }
    }

    fn ingest_contact_message(
        &mut self,
        sender_prefix: Vec<u8>,
        text: String,
        timestamp: u32,
        snr: Option<f64>,
        hops: Option<usize>,
        now_ms: i64,
        out: &mut Vec<SessionEffect>,
    ) {
        let prefix_hex = to_hex(&sender_prefix);
        let matched = self
            .contacts
            .values()
            .find(|c| c.public_key.starts_with(&prefix_hex))
            .cloned();
        let (conversation, sender_name) = match matched {
            Some(c) => (contact_conversation(&c.public_key), Some(c.name)),
            None => (prefix_conversation(&prefix_hex), Some(prefix_hex.clone())),
        };
        let id = self.alloc_msg_id(now_ms);
        let record = MessageRecord {
            id,
            conversation: conversation.clone(),
            direction: MessageDirection::In,
            text,
            sender_name,
            timestamp,
            received_at: now_ms,
            snr,
            hops,
            status: MessageStatus::Delivered,
            ack_tag: None,
            round_trip_ms: None,
            error: None,
        };
        self.messages
            .entry(conversation.clone())
            .or_default()
            .push(record.clone());
        out.push(SessionEffect::MessageAdded { message: record });
        if self.focused.as_deref() != Some(conversation.as_str()) {
            let count = {
                let entry = self.unread.entry(conversation.clone()).or_insert(0);
                *entry += 1;
                *entry
            };
            out.push(SessionEffect::UnreadChanged { conversation, count });
        }
    }

    fn ingest_channel_message(
        &mut self,
        channel_index: u8,
        raw_text: String,
        timestamp: u32,
        snr: Option<f64>,
        hops: Option<usize>,
        now_ms: i64,
        out: &mut Vec<SessionEffect>,
    ) {
        let conversation = channel_conversation(channel_index);
        let (sender_name, text) = match raw_text.split_once(": ") {
            Some((name, body)) if !name.is_empty() && name.len() <= 40 => {
                (Some(name.to_string()), body.to_string())
            }
            _ => (None, raw_text),
        };
        let id = self.alloc_msg_id(now_ms);
        let record = MessageRecord {
            id,
            conversation: conversation.clone(),
            direction: MessageDirection::In,
            text,
            sender_name,
            timestamp,
            received_at: now_ms,
            snr,
            hops,
            status: MessageStatus::Delivered,
            ack_tag: None,
            round_trip_ms: None,
            error: None,
        };
        self.messages
            .entry(conversation.clone())
            .or_default()
            .push(record.clone());
        out.push(SessionEffect::MessageAdded { message: record });
        if self.focused.as_deref() != Some(conversation.as_str()) {
            let count = {
                let entry = self.unread.entry(conversation.clone()).or_insert(0);
                *entry += 1;
                *entry
            };
            out.push(SessionEffect::UnreadChanged { conversation, count });
        }
    }

    fn upsert_contact(&mut self, rec: ContactRecord, out: &mut Vec<SessionEffect>) {
        let key = rec.public_key.to_ascii_lowercase();
        let name = rec.name.clone();
        self.contacts.insert(key.clone(), rec);
        self.reconcile_prefix_conversation(&key, &name, out);
    }

    fn reconcile_prefix_conversation(
        &mut self,
        full_key_hex: &str,
        name: &str,
        out: &mut Vec<SessionEffect>,
    ) {
        let prefix_len = PUB_KEY_PREFIX_SIZE * 2;
        if full_key_hex.len() < prefix_len {
            return;
        }
        let prefix_conv = prefix_conversation(&full_key_hex[..prefix_len]);
        let full_conv = contact_conversation(full_key_hex);
        if let Some(mut orphaned) = self.messages.remove(&prefix_conv) {
            out.push(SessionEffect::ConversationCleared {
                conversation: prefix_conv.clone(),
            });
            for msg in &mut orphaned {
                msg.conversation = full_conv.clone();
                if msg.direction == MessageDirection::In && !name.is_empty() {
                    msg.sender_name = Some(name.to_string());
                }
                out.push(SessionEffect::MessageAdded {
                    message: msg.clone(),
                });
            }
            let target = self.messages.entry(full_conv.clone()).or_default();
            target.extend(orphaned);
            target.sort_by_key(|m| (m.received_at, m.timestamp));
        }
        if let Some(count) = self.unread.remove(&prefix_conv) {
            out.push(SessionEffect::UnreadChanged {
                conversation: prefix_conv.clone(),
                count: 0,
            });
            let next_count = {
                let e = self.unread.entry(full_conv.clone()).or_insert(0);
                *e += count;
                *e
            };
            out.push(SessionEffect::UnreadChanged {
                conversation: full_conv.clone(),
                count: next_count,
            });
        }
        if self.focused.as_deref() == Some(prefix_conv.as_str()) {
            self.focused = Some(full_conv);
        }
    }

    fn mark_message_failed(
        &mut self,
        conversation: &str,
        message_id: &str,
        error: String,
    ) -> Option<MessageRecord> {
        if let Some(list) = self.messages.get_mut(conversation) {
            if let Some(msg) = list.iter_mut().rev().find(|m| m.id == message_id) {
                msg.status = MessageStatus::Failed;
                msg.error = Some(error);
                return Some(msg.clone());
            }
        }
        None
    }
}

fn prepare_cli_command(draft: &str) -> String {
    let trimmed = draft.trim();
    if trimmed.is_empty() {
        return String::new();
    }
    let lower = trimmed.to_ascii_lowercase();
    if lower == "set guest.password"
        || lower == "room set guest.password"
        || lower == "set owner.info"
        || lower == "room set owner.info"
    {
        format!("{trimmed} ")
    } else {
        trimmed.to_string()
    }
}

fn mask_cli_command(cmd: &str) -> String {
    let lower = cmd.to_ascii_lowercase();
    for prefix in ["password ", "set guest.password ", "set prv.key ", "set wifi.pwd "] {
        if lower.starts_with(prefix) && cmd.len() > prefix.len() {
            let arg = &cmd[prefix.len()..];
            if !arg.trim().is_empty() {
                return format!("{}••••••", &cmd[..prefix.len()]);
            }
        }
    }
    cmd.to_string()
}

fn mask_cli_reply(reply: &str) -> String {
    let lower = reply.to_ascii_lowercase();
    if let Some(pos) = lower.find("password now:") {
        let head_end = pos + "password now:".len();
        let rest = &reply[head_end..];
        let ws_len = rest.len() - rest.trim_start().len();
        return format!("{}••••••", &reply[..head_end + ws_len]);
    }
    reply.to_string()
}

fn split_cli_tag(text: &str) -> (Option<String>, &str) {
    let bytes = text.as_bytes();
    if bytes.len() >= 3
        && bytes[2] == b'|'
        && bytes[0].is_ascii_hexdigit()
        && bytes[1].is_ascii_hexdigit()
    {
        (Some(text[..2].to_ascii_lowercase()), &text[3..])
    } else {
        (None, text)
    }
}
