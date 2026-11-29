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
    codes::{
        CTL_NODE_DISCOVER_RESP, PUB_KEY_PREFIX_SIZE, REACTION_DATA_TYPE, STATS_TYPE_CORE,
        STATS_TYPE_PACKETS, STATS_TYPE_RADIO, TXT_TYPE_PLAIN,
    },
    commands,
    frames::{
        read_neighbours, read_node_stats, Contact, DeviceInfo, Frame, NodeStats, SelfInfo,
    },
    lpp::LppReading,
    packet::parse_raw_packet,
    reaction::{
        decode_reaction, direct_reaction_text, encode_reaction, message_hash,
        parse_direct_reaction, parse_text_reaction, Reaction,
    },
    region::{region_key, region_name},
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
    #[serde(default)]
    pub multi_acks: u8,
    #[serde(default)]
    pub advert_loc_policy: u8,
    #[serde(default)]
    pub telemetry_mode_base: u8,
    #[serde(default)]
    pub telemetry_mode_location: u8,
    #[serde(default)]
    pub telemetry_mode_environment: u8,
    #[serde(default)]
    pub manual_add_contacts: u8,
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
            multi_acks: info.multi_acks,
            advert_loc_policy: info.advert_loc_policy,
            telemetry_mode_base: info.telemetry_mode_base,
            telemetry_mode_location: info.telemetry_mode_location,
            telemetry_mode_environment: info.telemetry_mode_environment,
            manual_add_contacts: info.manual_add_contacts,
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

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ReactionRecord {
    pub emoji: String,
    pub by: String,
    #[serde(default)]
    pub stamp: u32,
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
    #[serde(default)]
    pub reactions: Vec<ReactionRecord>,
    #[serde(default)]
    pub attempt: u8,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct LoginRecord {
    pub ok: bool,
    pub role: Option<u8>,
    #[serde(default)]
    pub firmware_level: Option<u8>,
    #[serde(default)]
    pub server_time: Option<u32>,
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
    #[serde(default)]
    pub unread_reactions: BTreeMap<String, String>,
    pub focused: Option<String>,
    pub error: Option<String>,
    #[serde(default)]
    pub logins: BTreeMap<String, LoginRecord>,
    #[serde(default)]
    pub consoles: BTreeMap<String, Vec<ConsoleEntryRecord>>,
    #[serde(default)]
    pub own_console: Vec<ConsoleEntryRecord>,
    #[serde(default)]
    pub telemetry: BTreeMap<String, TelemetryRecord>,
    #[serde(default)]
    pub node_stats: BTreeMap<String, NodeStatsRecord>,
    #[serde(default)]
    pub node_neighbours: BTreeMap<String, Vec<NeighbourRecord>>,
    #[serde(default)]
    pub last_trace: Option<TraceRecord>,
    #[serde(default)]
    pub discovered_nodes: Vec<DiscoverHitRecord>,
    #[serde(default)]
    pub air_packets: Vec<AirPacketRecord>,
    #[serde(default)]
    pub own_stats: OwnStatsRecord,
    #[serde(default)]
    pub flood_region: Option<String>,
    #[serde(default)]
    pub exported_private_key: Option<String>,
}

impl Default for MetaSnapshot {
    fn default() -> Self {
        Self {
            status: SessionStatus::Disconnected,
            self_info: None,
            device_info: None,
            battery: None,
            contacts: Vec::new(),
            channels: Vec::new(),
            unread: BTreeMap::new(),
            unread_reactions: BTreeMap::new(),
            focused: None,
            error: None,
            logins: BTreeMap::new(),
            consoles: BTreeMap::new(),
            own_console: Vec::new(),
            telemetry: BTreeMap::new(),
            node_stats: BTreeMap::new(),
            node_neighbours: BTreeMap::new(),
            last_trace: None,
            discovered_nodes: Vec::new(),
            air_packets: Vec::new(),
            own_stats: OwnStatsRecord::default(),
            flood_region: None,
            exported_private_key: None,
        }
    }
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct TelemetryRecord {
    pub readings: Vec<LppReading>,
    pub at_ms: i64,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct NodeStatsRecord {
    pub stats: NodeStats,
    pub at_ms: i64,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct NeighbourRecord {
    pub prefix_hex: String,
    pub heard_secs_ago: u32,
    pub snr: f64,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct TraceRecord {
    pub tag: u32,
    pub path_hex: String,
    pub hashes_hex: String,
    pub snrs: Vec<f64>,
    pub at_ms: i64,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DiscoverHitRecord {
    pub key_hex: String,
    pub node_type: u8,
    pub snr_in: f64,
    pub snr_out: f64,
    pub rssi: i8,
    pub at_ms: i64,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct AirPacketRecord {
    pub at_ms: i64,
    pub snr: f64,
    pub rssi: i8,
    pub route_type: u8,
    pub payload_type: u8,
    pub hops: usize,
    pub size: usize,
    pub raw_hex: String,
}

#[derive(Clone, Debug, Default, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct OwnStatsRecord {
    pub uptime_secs: Option<u32>,
    pub noise_floor: Option<i16>,
    pub last_rssi: Option<i8>,
    pub last_snr: Option<f64>,
    pub tx_air_secs: Option<u32>,
    pub rx_air_secs: Option<u32>,
    pub packets_recv: Option<u32>,
    pub packets_sent: Option<u32>,
    pub recv_errors: Option<u32>,
    pub at_ms: i64,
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
    #[serde(default)]
    pub unread_reactions: BTreeMap<String, String>,
    pub focused: Option<String>,
    pub error: Option<String>,
    #[serde(default)]
    pub logins: BTreeMap<String, LoginRecord>,
    #[serde(default)]
    pub consoles: BTreeMap<String, Vec<ConsoleEntryRecord>>,
    #[serde(default)]
    pub own_console: Vec<ConsoleEntryRecord>,
    #[serde(default)]
    pub telemetry: BTreeMap<String, TelemetryRecord>,
    #[serde(default)]
    pub node_stats: BTreeMap<String, NodeStatsRecord>,
    #[serde(default)]
    pub node_neighbours: BTreeMap<String, Vec<NeighbourRecord>>,
    #[serde(default)]
    pub last_trace: Option<TraceRecord>,
    #[serde(default)]
    pub discovered_nodes: Vec<DiscoverHitRecord>,
    #[serde(default)]
    pub air_packets: Vec<AirPacketRecord>,
    #[serde(default)]
    pub own_stats: OwnStatsRecord,
    #[serde(default)]
    pub flood_region: Option<String>,
    #[serde(default)]
    pub exported_private_key: Option<String>,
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
            unread_reactions: BTreeMap::new(),
            focused: None,
            error: None,
            logins: BTreeMap::new(),
            consoles: BTreeMap::new(),
            own_console: Vec::new(),
            telemetry: BTreeMap::new(),
            node_stats: BTreeMap::new(),
            node_neighbours: BTreeMap::new(),
            last_trace: None,
            discovered_nodes: Vec::new(),
            air_packets: Vec::new(),
            own_stats: OwnStatsRecord::default(),
            flood_region: None,
            exported_private_key: None,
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
    MessageDeleted { conversation: String, message_id: String },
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
    SendReaction,
    SendAdvert,
    SetAdvertName(String),
    SetRadioParams {
        frequency_khz: u32,
        bandwidth_hz: u32,
        spreading_factor: u8,
        coding_rate: u8,
        repeat: Option<bool>,
    },
    SetTxPower(i8),
    SetAdvertLatLon { lat: f64, lon: f64 },
    SetPathHashMode(u8),
    SetOtherParams(commands::OtherParams),
    SetDefaultFloodScope(Option<String>),
    SetDevicePin(u32),
    ExportPrivateKey,
    ImportPrivateKey,
    FactoryReset,
    AddUpdateContact(ContactRecord),
    ShareContact(String),
    ResetPath(String),
    RemoveContact(String),
    SetChannel { index: u8, name: String, secret_hex: String },
    Reboot,
    SendLogin { key: String },
    Logout { key: String },
    SendCli { key: String, entry_id: String },
    RunOwnCli { key: Option<String>, entry_id: String, tag: String },
    SendTelemetryReq { target: String },
    SendStatusReq { key: String },
    SendNeighboursReq { key: String, prefix_len: usize },
    SendTracePath { tag: u32, path_hex: String },
    SendPathDiscovery { key: String },
    SendNodeDiscover { tag: u32 },
    GetStatsCore,
    GetStatsRadio,
    GetStatsPackets,
    GetDefaultFloodScope,
}

const DEFAULT_APP_NAME: &str = "Ommesh";
const DEFAULT_MAX_CHANNELS: u8 = 8;
const MAX_AIR_PACKETS: usize = 80;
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
    unread_reactions: BTreeMap<String, String>,
    logins: BTreeMap<String, LoginRecord>,
    consoles: BTreeMap<String, Vec<ConsoleEntryRecord>>,
    own_console: Vec<ConsoleEntryRecord>,
    telemetry: BTreeMap<String, TelemetryRecord>,
    node_stats: BTreeMap<String, NodeStatsRecord>,
    node_neighbours: BTreeMap<String, Vec<NeighbourRecord>>,
    last_trace: Option<TraceRecord>,
    discovered_nodes: Vec<DiscoverHitRecord>,
    air_packets: Vec<AirPacketRecord>,
    own_stats: OwnStatsRecord,
    flood_region: Option<String>,
    exported_private_key: Option<String>,
    pending_binary: HashMap<u32, (String, usize)>,
    active_discover_tag: Option<u32>,
    pending_trace_path: HashMap<u32, String>,
    focused: Option<String>,
    error: Option<String>,
    pending: HashMap<RequestId, PendingOp>,
    pending_acks: HashMap<u32, (String, String)>,
    timers: HashMap<u64, (RequestId, u64)>,
    timer_by_req_gen: HashMap<(RequestId, u64), u64>,
    next_timer_id: u64,
    next_msg_seq: u64,
    next_tag: u32,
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
            unread_reactions: BTreeMap::new(),
            logins: BTreeMap::new(),
            consoles: BTreeMap::new(),
            own_console: Vec::new(),
            telemetry: BTreeMap::new(),
            node_stats: BTreeMap::new(),
            node_neighbours: BTreeMap::new(),
            last_trace: None,
            discovered_nodes: Vec::new(),
            air_packets: Vec::new(),
            own_stats: OwnStatsRecord::default(),
            flood_region: None,
            exported_private_key: None,
            pending_binary: HashMap::new(),
            active_discover_tag: None,
            pending_trace_path: HashMap::new(),
            focused: None,
            error: None,
            pending: HashMap::new(),
            pending_acks: HashMap::new(),
            timers: HashMap::new(),
            timer_by_req_gen: HashMap::new(),
            next_timer_id: 1,
            next_msg_seq: 1,
            next_tag: 1,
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
            unread_reactions: meta.unread_reactions,
            focused: meta.focused,
            error: meta.error,
            logins: meta.logins,
            consoles: meta.consoles,
            own_console: meta.own_console,
            telemetry: meta.telemetry,
            node_stats: meta.node_stats,
            node_neighbours: meta.node_neighbours,
            last_trace: meta.last_trace,
            discovered_nodes: meta.discovered_nodes,
            air_packets: meta.air_packets,
            own_stats: meta.own_stats,
            flood_region: meta.flood_region,
            exported_private_key: meta.exported_private_key,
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
        self.unread_reactions = snapshot.unread_reactions;
        self.logins = snapshot.logins;
        self.consoles = snapshot.consoles;
        for list in self.consoles.values_mut() {
            for entry in list.iter_mut() {
                if entry.status == "queued" || entry.status == "waiting" {
                    entry.status = "timeout".into();
                }
            }
        }
        self.own_console = snapshot.own_console;
        for entry in self.own_console.iter_mut() {
            if entry.status == "queued" || entry.status == "waiting" {
                entry.status = "timeout".into();
            }
        }
        self.telemetry = snapshot.telemetry;
        self.node_stats = snapshot.node_stats;
        self.node_neighbours = snapshot.node_neighbours;
        self.flood_region = snapshot.flood_region;
        // On restart no conversation is open yet until the UI explicitly focuses one.
        self.focused = None;
        self.next_msg_seq = self
            .messages
            .values()
            .map(|v| v.len() as u64)
            .sum::<u64>()
            + 1;
    }

    /// Merges a backup snapshot into the current session (preserving live connection status).
    pub fn restore_backup(&mut self, snapshot: SessionSnapshot) -> Vec<SessionEffect> {
        let mut out = Vec::new();
        for c in snapshot.contacts {
            let key = c.public_key.to_ascii_lowercase();
            self.contacts.entry(key).or_insert(c);
        }
        for ch in snapshot.channels {
            self.channels.entry(ch.index).or_insert(ch);
        }
        for (conv, msgs) in snapshot.messages {
            let dst = self.messages.entry(conv).or_default();
            for m in msgs {
                if !dst.iter().any(|existing| existing.id == m.id) {
                    out.push(SessionEffect::MessageAdded { message: m.clone() });
                    dst.push(m);
                }
            }
            dst.sort_by_key(|m| (m.received_at, m.timestamp));
        }
        for (k, v) in snapshot.logins {
            self.logins.entry(k).or_insert(v);
        }
        out.push(SessionEffect::PersistRequired);
        out.push(SessionEffect::MetaChanged);
        out.push(SessionEffect::StateChanged);
        out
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
            unread_reactions: self.unread_reactions.clone(),
            focused: self.focused.clone(),
            error: self.error.clone(),
            logins: self.logins.clone(),
            consoles: self.consoles.clone(),
            own_console: self.own_console.clone(),
            telemetry: self.telemetry.clone(),
            node_stats: self.node_stats.clone(),
            node_neighbours: self.node_neighbours.clone(),
            last_trace: self.last_trace.clone(),
            discovered_nodes: self.discovered_nodes.clone(),
            air_packets: self.air_packets.clone(),
            own_stats: self.own_stats.clone(),
            flood_region: self.flood_region.clone(),
            exported_private_key: self.exported_private_key.clone(),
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
            unread_reactions: meta.unread_reactions,
            focused: meta.focused,
            error: meta.error,
            logins: meta.logins,
            consoles: meta.consoles,
            own_console: meta.own_console,
            telemetry: meta.telemetry,
            node_stats: meta.node_stats,
            node_neighbours: meta.node_neighbours,
            last_trace: meta.last_trace,
            discovered_nodes: meta.discovered_nodes,
            air_packets: meta.air_packets,
            own_stats: meta.own_stats,
            flood_region: meta.flood_region,
            exported_private_key: meta.exported_private_key,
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
            reactions: Vec::new(),
            attempt: 0,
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
            reactions: Vec::new(),
            attempt: 0,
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
        self.set_radio_params_ext(
            frequency_khz,
            bandwidth_hz,
            spreading_factor,
            coding_rate,
            None,
            now_ms,
        )
    }

    pub fn set_radio_params_ext(
        &mut self,
        frequency_khz: u32,
        bandwidth_hz: u32,
        spreading_factor: u8,
        coding_rate: u8,
        repeat: Option<bool>,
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
            repeat,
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
                repeat,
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
            tag,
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

    pub fn clear_console(&mut self, public_key_hex: &str) -> Vec<SessionEffect> {
        let key_hex = public_key_hex.to_ascii_lowercase();
        let removed_remote = self.consoles.remove(&key_hex).is_some();
        let is_self = self
            .self_info
            .as_ref()
            .is_some_and(|s| s.public_key.eq_ignore_ascii_case(&key_hex));
        let removed_own = if is_self && !self.own_console.is_empty() {
            self.own_console.clear();
            true
        } else {
            false
        };
        if removed_remote || removed_own {
            vec![
                SessionEffect::PersistRequired,
                SessionEffect::MetaChanged,
                SessionEffect::StateChanged,
            ]
        } else {
            Vec::new()
        }
    }

    pub fn clear_unread_reactions(&mut self, conversation: &str) -> Vec<SessionEffect> {
        if self.unread_reactions.remove(conversation).is_some() {
            vec![
                SessionEffect::PersistRequired,
                SessionEffect::MetaChanged,
                SessionEffect::StateChanged,
            ]
        } else {
            Vec::new()
        }
    }

    /// Toggles and transmits an emoji reaction over LoRa (ChannelData for channels, direct text reaction for DMs).
    pub fn send_reaction(
        &mut self,
        conversation: &str,
        message_id: &str,
        emoji: &str,
        now_ms: i64,
    ) -> Vec<SessionEffect> {
        let mut out = Vec::new();
        let me = self
            .self_info
            .as_ref()
            .map(|s| s.name.clone())
            .filter(|s| !s.is_empty())
            .unwrap_or_else(|| "Me".into());

        let Some(list) = self.messages.get_mut(conversation) else {
            return out;
        };
        let Some(msg) = list.iter_mut().find(|m| m.id == message_id) else {
            return out;
        };

        let existing_idx = msg
            .reactions
            .iter()
            .position(|r| r.by == me && r.emoji == emoji);
        let wire_emoji = if let Some(idx) = existing_idx {
            msg.reactions.remove(idx);
            ""
        } else {
            msg.reactions.push(ReactionRecord {
                emoji: emoji.to_string(),
                by: me.clone(),
                stamp: (now_ms / 1000).max(0) as u32,
            });
            emoji
        };

        let updated = msg.clone();
        let target_hash = message_hash(&msg.text, msg.timestamp);
        let stamp = (now_ms / 1000).max(0) as u32;
        out.push(SessionEffect::MessageUpdated { message: updated });

        if let Some(client) = self.client.as_mut() {
            if let Some(ch_str) = conversation.strip_prefix("ch:") {
                if let Ok(ch_idx) = ch_str.parse::<u8>() {
                    let reaction = Reaction {
                        target: target_hash.to_vec(),
                        emoji: wire_emoji.to_string(),
                        by: me,
                        stamp,
                    };
                    if let Ok(payload) = encode_reaction(&reaction) {
                        if let Ok(cmd) = commands::send_channel_data(
                            ch_idx,
                            REACTION_DATA_TYPE,
                            &payload,
                            None,
                            1,
                        ) {
                            let (id, effs) =
                                client.enqueue(RequestSpec::ok("sendChannelReaction", cmd));
                            self.pending.insert(id, PendingOp::SendReaction);
                            self.translate_client_effects(effs, now_ms, &mut out);
                        }
                    }
                }
            } else if let Some(key_hex) = conversation.strip_prefix("c:") {
                if let Ok(key_bytes) = from_hex(key_hex) {
                    if key_bytes.len() >= PUB_KEY_PREFIX_SIZE {
                        let body = direct_reaction_text(wire_emoji, &target_hash);
                        if let Ok(cmd) = commands::send_text_message(
                            &key_bytes[..PUB_KEY_PREFIX_SIZE],
                            &body,
                            TXT_TYPE_PLAIN,
                            0,
                            stamp,
                        ) {
                            let (id, effs) = client.enqueue_send_text_message(cmd, now_ms);
                            self.pending.insert(id, PendingOp::SendReaction);
                            self.translate_client_effects(effs, now_ms, &mut out);
                        }
                    }
                }
            }
        }

        out.push(SessionEffect::PersistRequired);
        out.push(SessionEffect::StateChanged);
        out
    }

    pub fn delete_message(&mut self, conversation: &str, message_id: &str) -> Vec<SessionEffect> {
        let Some(list) = self.messages.get_mut(conversation) else {
            return Vec::new();
        };
        let before = list.len();
        list.retain(|m| m.id != message_id);
        if list.len() != before {
            self.pending_acks
                .retain(|_, (conv, id)| !(conv == conversation && id == message_id));
            vec![
                SessionEffect::MessageDeleted {
                    conversation: conversation.to_string(),
                    message_id: message_id.to_string(),
                },
                SessionEffect::StateChanged,
            ]
        } else {
            Vec::new()
        }
    }

    pub fn retry_message(
        &mut self,
        conversation: &str,
        message_id: &str,
        flood: bool,
        now_ms: i64,
    ) -> Vec<SessionEffect> {
        let mut out = Vec::new();
        let Some(list) = self.messages.get_mut(conversation) else {
            return out;
        };
        let Some(msg) = list.iter_mut().find(|m| m.id == message_id) else {
            return out;
        };
        let text = msg.text.clone();
        let next_attempt = msg.attempt.saturating_add(1).min(3);
        msg.attempt = next_attempt;
        msg.status = MessageStatus::Sending;
        msg.error = None;
        let timestamp = (now_ms / 1000).max(0) as u32;
        msg.timestamp = timestamp;
        let updated = msg.clone();
        out.push(SessionEffect::MessageUpdated { message: updated });

        if let Some(key_hex) = conversation.strip_prefix("c:") {
            if flood {
                out.extend(self.reset_contact_path(key_hex, now_ms));
            }
            if let Ok(key_bytes) = from_hex(key_hex) {
                if key_bytes.len() >= PUB_KEY_PREFIX_SIZE {
                    if let Ok(cmd) = commands::send_text_message(
                        &key_bytes[..PUB_KEY_PREFIX_SIZE],
                        &text,
                        TXT_TYPE_PLAIN,
                        next_attempt,
                        timestamp,
                    ) {
                        if let Some(client) = self.client.as_mut() {
                            let (id, effs) = client.enqueue_send_text_message(cmd, now_ms);
                            self.pending.insert(
                                id,
                                PendingOp::SendDirect {
                                    message_id: message_id.to_string(),
                                    conversation: conversation.to_string(),
                                },
                            );
                            self.translate_client_effects(effs, now_ms, &mut out);
                        } else {
                            self.mark_message_failed(
                                conversation,
                                message_id,
                                "Radio disconnected".into(),
                            );
                        }
                    }
                }
            }
        } else if let Some(ch_str) = conversation.strip_prefix("ch:") {
            if let Ok(ch_idx) = ch_str.parse::<u8>() {
                let sender_name = self.self_info.as_ref().map(|s| s.name.clone());
                if let Ok(cmd) = commands::send_channel_text_message(
                    ch_idx,
                    &text,
                    timestamp,
                    sender_name.as_deref(),
                ) {
                    if let Some(client) = self.client.as_mut() {
                        let (id, effs) =
                            client.enqueue(RequestSpec::ok("sendChannelTextMessage", cmd));
                        self.pending.insert(
                            id,
                            PendingOp::SendChannel {
                                message_id: message_id.to_string(),
                                conversation: conversation.to_string(),
                            },
                        );
                        self.translate_client_effects(effs, now_ms, &mut out);
                    } else {
                        self.mark_message_failed(
                            conversation,
                            message_id,
                            "Radio disconnected".into(),
                        );
                    }
                }
            }
        }
        out.push(SessionEffect::PersistRequired);
        out.push(SessionEffect::StateChanged);
        out
    }

    pub fn add_contact_by_key(
        &mut self,
        public_key_hex: &str,
        name: &str,
        kind: u8,
        now_ms: i64,
    ) -> Vec<SessionEffect> {
        let mut out = Vec::new();
        let key_hex = public_key_hex.trim().to_ascii_lowercase();
        let Ok(key_bytes) = from_hex(&key_hex) else {
            return out;
        };
        if key_bytes.len() != 32 {
            return out;
        }
        let clean_name = if name.trim().is_empty() {
            key_hex.chars().take(8).collect::<String>().to_uppercase()
        } else {
            name.trim().to_string()
        };
        let existing = self.contacts.get(&key_hex).cloned();
        let rec = ContactRecord {
            public_key: key_hex.clone(),
            kind: existing.as_ref().map(|c| c.kind).unwrap_or(kind.max(1)),
            flags: existing.as_ref().map(|c| c.flags).unwrap_or(0),
            out_path_len: existing.as_ref().map(|c| c.out_path_len).unwrap_or(0xFF),
            out_path: existing.as_ref().map(|c| c.out_path.clone()).unwrap_or_default(),
            name: clean_name,
            last_advert: existing
                .as_ref()
                .map(|c| c.last_advert)
                .unwrap_or((now_ms / 1000).max(0) as u32),
            lat: existing.as_ref().map(|c| c.lat).unwrap_or(0.0),
            lon: existing.as_ref().map(|c| c.lon).unwrap_or(0.0),
            last_mod: (now_ms / 1000).max(0) as u32,
        };
        out.extend(self.push_contact_record(rec, now_ms));
        out
    }

    /// Adds a repeater/node that answered "Who hears me" by its full 64-hex key,
    /// matching `packages/meshcore/src/session.ts#addHeard`: direct 0-hop route,
    /// empty name, and `last_advert = 0` so its own advert overwrites name & position.
    pub fn add_heard_contact(
        &mut self,
        public_key_hex: &str,
        kind: u8,
        now_ms: i64,
    ) -> Vec<SessionEffect> {
        let mut out = Vec::new();
        let key_hex = public_key_hex.trim().to_ascii_lowercase();
        let Ok(key_bytes) = from_hex(&key_hex) else {
            return out;
        };
        if key_bytes.len() != 32 || kind == 0 {
            return out;
        }
        if self.contacts.contains_key(&key_hex) {
            return out;
        }
        let rec = ContactRecord {
            public_key: key_hex,
            kind,
            flags: 0,
            out_path_len: 0,
            out_path: String::new(),
            name: String::new(),
            last_advert: 0,
            lat: 0.0,
            lon: 0.0,
            last_mod: 0,
        };
        out.extend(self.push_contact_record(rec, now_ms));
        out
    }

    pub fn set_contact_favourite(
        &mut self,
        public_key_hex: &str,
        favourite: bool,
        now_ms: i64,
    ) -> Vec<SessionEffect> {
        let key_hex = public_key_hex.to_ascii_lowercase();
        let Some(mut rec) = self.contacts.get(&key_hex).cloned() else {
            return Vec::new();
        };
        if favourite {
            rec.flags |= 0x01;
        } else {
            rec.flags &= !0x01;
        }
        rec.last_mod = (now_ms / 1000).max(0) as u32;
        self.push_contact_record(rec, now_ms)
    }

    pub fn rename_contact(
        &mut self,
        public_key_hex: &str,
        name: &str,
        now_ms: i64,
    ) -> Vec<SessionEffect> {
        let trimmed = name.trim();
        if trimmed.is_empty() {
            return Vec::new();
        }
        let key_hex = public_key_hex.to_ascii_lowercase();
        let Some(mut rec) = self.contacts.get(&key_hex).cloned() else {
            return Vec::new();
        };
        rec.name = trimmed.to_string();
        rec.last_mod = (now_ms / 1000).max(0) as u32;
        self.push_contact_record(rec, now_ms)
    }

    pub fn set_contact_path(
        &mut self,
        public_key_hex: &str,
        out_path_len: u8,
        out_path_hex: &str,
        now_ms: i64,
    ) -> Vec<SessionEffect> {
        let key_hex = public_key_hex.to_ascii_lowercase();
        let Some(mut rec) = self.contacts.get(&key_hex).cloned() else {
            return Vec::new();
        };
        rec.out_path_len = out_path_len;
        rec.out_path = out_path_hex.to_ascii_lowercase();
        rec.last_mod = (now_ms / 1000).max(0) as u32;
        self.push_contact_record(rec, now_ms)
    }

    fn push_contact_record(&mut self, rec: ContactRecord, now_ms: i64) -> Vec<SessionEffect> {
        let mut out = Vec::new();
        let Ok(pk_bytes) = from_hex(&rec.public_key) else {
            return out;
        };
        let path_bytes = from_hex(&rec.out_path).unwrap_or_default();
        let input = commands::ContactRecordInput {
            public_key: pk_bytes,
            kind: rec.kind,
            flags: rec.flags,
            out_path_len: rec.out_path_len,
            out_path: path_bytes,
            name: rec.name.clone(),
            last_advert: rec.last_advert,
            lat: rec.lat,
            lon: rec.lon,
            last_mod: Some(rec.last_mod),
        };
        let Ok(cmd) = commands::add_update_contact(&input) else {
            return out;
        };
        if let Some(client) = self.client.as_mut() {
            let (id, effs) = client.enqueue(RequestSpec::ok("addUpdateContact", cmd));
            self.pending.insert(id, PendingOp::AddUpdateContact(rec.clone()));
            self.translate_client_effects(effs, now_ms, &mut out);
        }
        self.upsert_contact(rec, &mut out);
        out.push(SessionEffect::PersistRequired);
        out.push(SessionEffect::MetaChanged);
        out.push(SessionEffect::StateChanged);
        out
    }

    pub fn share_contact(&mut self, public_key_hex: &str, now_ms: i64) -> Vec<SessionEffect> {
        let mut out = Vec::new();
        let Ok(pk) = from_hex(public_key_hex) else {
            return out;
        };
        let Ok(cmd) = commands::share_contact(&pk) else {
            return out;
        };
        let Some(client) = self.client.as_mut() else {
            return out;
        };
        let (id, effs) = client.enqueue(RequestSpec::ok("shareContact", cmd));
        self.pending
            .insert(id, PendingOp::ShareContact(public_key_hex.to_ascii_lowercase()));
        self.translate_client_effects(effs, now_ms, &mut out);
        out
    }

    pub fn refresh_contacts(&mut self, now_ms: i64) -> Vec<SessionEffect> {
        let mut out = Vec::new();
        let Some(client) = self.client.as_mut() else {
            return out;
        };
        let (id, effs) = client.enqueue_get_contacts(None);
        self.pending.insert(id, PendingOp::GetContacts);
        self.translate_client_effects(effs, now_ms, &mut out);
        out
    }

    pub fn resync(&mut self, now_ms: i64) -> Vec<SessionEffect> {
        let mut out = Vec::new();
        out.extend(self.refresh_contacts(now_ms));
        out.extend(self.refresh_battery(now_ms));
        out.extend(self.request_own_stats(now_ms));
        out.extend(self.send_telemetry_req(None, now_ms));
        let max_ch = self
            .device_info
            .as_ref()
            .map(|d| d.max_channels.clamp(1, 32))
            .unwrap_or(DEFAULT_MAX_CHANNELS);
        self.enqueue_channels_and_sync(max_ch, now_ms, &mut out);
        out
    }

    pub fn set_device_time(&mut self, unix_secs: u32, now_ms: i64) -> Vec<SessionEffect> {
        let mut out = Vec::new();
        let Some(client) = self.client.as_mut() else {
            return out;
        };
        let (id, effs) = client.enqueue(RequestSpec::ok(
            "setDeviceTime",
            commands::set_device_time(unix_secs),
        ));
        self.pending.insert(id, PendingOp::SetTime);
        self.translate_client_effects(effs, now_ms, &mut out);
        out
    }

    pub fn set_path_hash_mode(&mut self, mode: u8, now_ms: i64) -> Vec<SessionEffect> {
        let mut out = Vec::new();
        let Some(client) = self.client.as_mut() else {
            return out;
        };
        let (id, effs) = client.enqueue(RequestSpec::ok(
            "setPathHashMode",
            commands::set_path_hash_mode(mode),
        ));
        self.pending.insert(id, PendingOp::SetPathHashMode(mode));
        self.translate_client_effects(effs, now_ms, &mut out);
        out
    }

    pub fn set_other_params(
        &mut self,
        params: commands::OtherParams,
        now_ms: i64,
    ) -> Vec<SessionEffect> {
        let mut out = Vec::new();
        let Some(client) = self.client.as_mut() else {
            return out;
        };
        let (id, effs) = client.enqueue(RequestSpec::ok(
            "setOtherParams",
            commands::set_other_params(&params),
        ));
        self.pending.insert(id, PendingOp::SetOtherParams(params));
        self.translate_client_effects(effs, now_ms, &mut out);
        out
    }

    pub fn set_default_flood_scope(
        &mut self,
        region: Option<&str>,
        now_ms: i64,
    ) -> Vec<SessionEffect> {
        let mut out = Vec::new();
        let normalized = region.and_then(region_name);
        let cmd = match normalized.as_deref() {
            Some(name) => {
                let key = region_key(name);
                match commands::set_default_flood_scope(Some((name, &key))) {
                    Ok(b) => b,
                    Err(_) => return out,
                }
            }
            None => match commands::set_default_flood_scope(None) {
                Ok(b) => b,
                Err(_) => return out,
            },
        };
        let Some(client) = self.client.as_mut() else {
            return out;
        };
        let (id, effs) = client.enqueue(RequestSpec::ok("setDefaultFloodScope", cmd));
        self.pending
            .insert(id, PendingOp::SetDefaultFloodScope(normalized));
        self.translate_client_effects(effs, now_ms, &mut out);
        out
    }

    pub fn set_device_pin(&mut self, pin: u32, now_ms: i64) -> Vec<SessionEffect> {
        let mut out = Vec::new();
        let Some(client) = self.client.as_mut() else {
            return out;
        };
        let (id, effs) = client.enqueue(RequestSpec::ok(
            "setDevicePin",
            commands::set_device_pin(pin),
        ));
        self.pending.insert(id, PendingOp::SetDevicePin(pin));
        self.translate_client_effects(effs, now_ms, &mut out);
        out
    }

    pub fn export_private_key(&mut self, now_ms: i64) -> Vec<SessionEffect> {
        let mut out = Vec::new();
        let Some(client) = self.client.as_mut() else {
            return out;
        };
        let (id, effs) = client.enqueue(RequestSpec::one(
            "exportPrivateKey",
            commands::export_private_key(),
            FrameKind::PrivateKey,
        ));
        self.pending.insert(id, PendingOp::ExportPrivateKey);
        self.translate_client_effects(effs, now_ms, &mut out);
        out
    }

    pub fn import_private_key(&mut self, key_hex: &str, now_ms: i64) -> Vec<SessionEffect> {
        let mut out = Vec::new();
        let Ok(bytes) = from_hex(key_hex.trim()) else {
            return out;
        };
        let Ok(cmd) = commands::import_private_key(&bytes) else {
            return out;
        };
        let Some(client) = self.client.as_mut() else {
            return out;
        };
        let (id, effs) = client.enqueue(RequestSpec::ok("importPrivateKey", cmd));
        self.pending.insert(id, PendingOp::ImportPrivateKey);
        self.translate_client_effects(effs, now_ms, &mut out);
        out
    }

    pub fn factory_reset(&mut self, now_ms: i64) -> Vec<SessionEffect> {
        let mut out = Vec::new();
        let Some(client) = self.client.as_mut() else {
            return out;
        };
        let (id, effs) = client.enqueue(RequestSpec::ok(
            "factoryReset",
            commands::factory_reset(),
        ));
        self.pending.insert(id, PendingOp::FactoryReset);
        self.translate_client_effects(effs, now_ms, &mut out);
        out
    }

    pub fn logout(&mut self, public_key_hex: &str, now_ms: i64) -> Vec<SessionEffect> {
        let mut out = Vec::new();
        let key_hex = public_key_hex.to_ascii_lowercase();
        let Ok(pk) = from_hex(&key_hex) else {
            return out;
        };
        let Ok(cmd) = commands::logout(&pk) else {
            return out;
        };
        self.logins.remove(&key_hex);
        if let Some(client) = self.client.as_mut() {
            let (id, effs) = client.enqueue(RequestSpec::ok("logout", cmd));
            self.pending.insert(id, PendingOp::Logout { key: key_hex });
            self.translate_client_effects(effs, now_ms, &mut out);
        }
        out.push(SessionEffect::PersistRequired);
        out.push(SessionEffect::MetaChanged);
        out.push(SessionEffect::StateChanged);
        out
    }

    pub fn run_own_cli(&mut self, command: &str, now_ms: i64) -> Vec<SessionEffect> {
        let mut out = Vec::new();
        let prepared = prepare_cli_command(command);
        if prepared.is_empty() {
            return out;
        }
        let self_key = self
            .self_info
            .as_ref()
            .map(|s| s.public_key.to_ascii_lowercase());
        let tag = self.alloc_cli_tag();
        let wire_cmd = format!("{tag}|{prepared}");
        let entry_id = self.alloc_msg_id(now_ms);
        let display_cmd = mask_cli_command(&prepared);
        let has_client = self.client.is_some();
        let entry = ConsoleEntryRecord {
            id: entry_id.clone(),
            command: display_cmd,
            tag: tag.clone(),
            reply: if has_client {
                None
            } else {
                Some("Radio disconnected".into())
            },
            status: if has_client { "waiting" } else { "failed" }.into(),
            error: if has_client {
                None
            } else {
                Some("Не подключено".into())
            },
            at_ms: now_ms,
        };
        if self.own_console.len() >= CONSOLE_LIMIT {
            let drop_n = self.own_console.len() - CONSOLE_LIMIT + 1;
            self.own_console.drain(0..drop_n);
        }
        self.own_console.push(entry.clone());
        if let Some(ref key) = self_key {
            let list = self.consoles.entry(key.clone()).or_default();
            if list.len() >= CONSOLE_LIMIT {
                let drop_n = list.len() - CONSOLE_LIMIT + 1;
                list.drain(0..drop_n);
            }
            list.push(entry);
        }
        if let Some(client) = self.client.as_mut() {
            let (id, effs) = client.enqueue(RequestSpec::one(
                "runCliCommand",
                commands::run_cli_command(&wire_cmd),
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
            self.translate_client_effects(effs, now_ms, &mut out);
        }
        out.push(SessionEffect::PersistRequired);
        out.push(SessionEffect::MetaChanged);
        out.push(SessionEffect::StateChanged);
        out
    }

    pub fn clear_own_console(&mut self) -> Vec<SessionEffect> {
        let mut changed = false;
        if !self.own_console.is_empty() {
            self.own_console.clear();
            changed = true;
        }
        if let Some(self_key) = self
            .self_info
            .as_ref()
            .map(|s| s.public_key.to_ascii_lowercase())
        {
            if self.consoles.remove(&self_key).is_some() {
                changed = true;
            }
        }
        if changed {
            vec![
                SessionEffect::PersistRequired,
                SessionEffect::MetaChanged,
                SessionEffect::StateChanged,
            ]
        } else {
            Vec::new()
        }
    }

    pub fn send_telemetry_req(
        &mut self,
        public_key_hex: Option<&str>,
        now_ms: i64,
    ) -> Vec<SessionEffect> {
        let mut out = Vec::new();
        let (target, pk_vec) = match public_key_hex {
            Some(hex_str) => {
                let Ok(bytes) = from_hex(hex_str) else {
                    return out;
                };
                (hex_str.to_ascii_lowercase(), Some(bytes))
            }
            None => ("self".to_string(), None),
        };
        let Ok(cmd) = commands::send_telemetry_req(pk_vec.as_deref()) else {
            return out;
        };
        let Some(client) = self.client.as_mut() else {
            return out;
        };
        let expect = if pk_vec.is_some() {
            FrameKind::Sent
        } else {
            FrameKind::Ok
        };
        let (id, effs) = client.enqueue(RequestSpec::one("sendTelemetryReq", cmd, expect));
        self.pending
            .insert(id, PendingOp::SendTelemetryReq { target });
        self.translate_client_effects(effs, now_ms, &mut out);
        out
    }

    pub fn send_status_req(&mut self, public_key_hex: &str, now_ms: i64) -> Vec<SessionEffect> {
        let mut out = Vec::new();
        let key_hex = public_key_hex.to_ascii_lowercase();
        let Ok(pk) = from_hex(&key_hex) else {
            return out;
        };
        let Ok(cmd) = commands::send_status_req(&pk) else {
            return out;
        };
        let Some(client) = self.client.as_mut() else {
            return out;
        };
        let (id, effs) = client.enqueue(RequestSpec::one("sendStatusReq", cmd, FrameKind::Sent));
        self.pending.insert(id, PendingOp::SendStatusReq { key: key_hex });
        self.translate_client_effects(effs, now_ms, &mut out);
        out
    }

    pub fn send_neighbours_req(
        &mut self,
        public_key_hex: &str,
        count: u8,
        offset: u16,
        now_ms: i64,
    ) -> Vec<SessionEffect> {
        let mut out = Vec::new();
        let key_hex = public_key_hex.to_ascii_lowercase();
        let Ok(pk) = from_hex(&key_hex) else {
            return out;
        };
        let tag = self.alloc_tag(now_ms);
        let prefix_len = 4usize;
        let body = commands::neighbours_request(count, offset, 0, prefix_len as u8, tag.to_le_bytes());
        let Ok(cmd) = commands::send_binary_req(&pk, &body) else {
            return out;
        };
        let Some(client) = self.client.as_mut() else {
            return out;
        };
        let (id, effs) = client.enqueue(RequestSpec::one("sendNeighboursReq", cmd, FrameKind::Sent));
        self.pending.insert(
            id,
            PendingOp::SendNeighboursReq {
                key: key_hex,
                prefix_len,
            },
        );
        self.translate_client_effects(effs, now_ms, &mut out);
        out
    }

    pub fn send_trace_path(
        &mut self,
        path_bytes: &[u8],
        flags: u8,
        now_ms: i64,
    ) -> Vec<SessionEffect> {
        let mut out = Vec::new();
        let tag = self.alloc_tag(now_ms);
        let auth = tag.wrapping_mul(2654435761);
        let cmd = commands::send_trace_path(tag, auth, flags, path_bytes);
        let path_hex = to_hex(path_bytes);
        let Some(client) = self.client.as_mut() else {
            return out;
        };
        let (id, effs) = client.enqueue(RequestSpec::one("sendTracePath", cmd, FrameKind::Sent));
        self.pending_trace_path.insert(tag, path_hex.clone());
        self.pending
            .insert(id, PendingOp::SendTracePath { tag, path_hex });
        self.translate_client_effects(effs, now_ms, &mut out);
        out
    }

    pub fn send_path_discovery(&mut self, public_key_hex: &str, now_ms: i64) -> Vec<SessionEffect> {
        let mut out = Vec::new();
        let key_hex = public_key_hex.to_ascii_lowercase();
        let Ok(pk) = from_hex(&key_hex) else {
            return out;
        };
        let Ok(cmd) = commands::send_path_discovery_req(&pk) else {
            return out;
        };
        let Some(client) = self.client.as_mut() else {
            return out;
        };
        let (id, effs) =
            client.enqueue(RequestSpec::one("sendPathDiscovery", cmd, FrameKind::Sent));
        self.pending
            .insert(id, PendingOp::SendPathDiscovery { key: key_hex });
        self.translate_client_effects(effs, now_ms, &mut out);
        out
    }

    pub fn send_node_discover(&mut self, filter: u8, now_ms: i64) -> Vec<SessionEffect> {
        let mut out = Vec::new();
        let tag = self.alloc_tag(now_ms);
        self.discovered_nodes.clear();
        self.active_discover_tag = Some(tag);
        let payload = commands::node_discover_request(tag, filter, false, 0);
        let cmd = commands::send_control_data(&payload);
        if let Some(client) = self.client.as_mut() {
            let (id, effs) = client.enqueue(RequestSpec::ok("sendNodeDiscover", cmd));
            self.pending.insert(id, PendingOp::SendNodeDiscover { tag });
            self.translate_client_effects(effs, now_ms, &mut out);
        }
        out.push(SessionEffect::StateChanged);
        out
    }

    pub fn stop_node_discover(&mut self) -> Vec<SessionEffect> {
        self.active_discover_tag = None;
        Vec::new()
    }

    pub fn request_own_stats(&mut self, now_ms: i64) -> Vec<SessionEffect> {
        let mut out = Vec::new();
        let Some(client) = self.client.as_mut() else {
            return out;
        };
        let mut all = Vec::new();
        let (id1, e1) = client.enqueue(RequestSpec::one(
            "getStatsCore",
            commands::get_stats(STATS_TYPE_CORE),
            FrameKind::StatsCore,
        ));
        self.pending.insert(id1, PendingOp::GetStatsCore);
        all.extend(e1);
        let (id2, e2) = client.enqueue(RequestSpec::one(
            "getStatsRadio",
            commands::get_stats(STATS_TYPE_RADIO),
            FrameKind::StatsRadio,
        ));
        self.pending.insert(id2, PendingOp::GetStatsRadio);
        all.extend(e2);
        let (id3, e3) = client.enqueue(RequestSpec::one(
            "getStatsPackets",
            commands::get_stats(STATS_TYPE_PACKETS),
            FrameKind::StatsPackets,
        ));
        self.pending.insert(id3, PendingOp::GetStatsPackets);
        all.extend(e3);
        self.translate_client_effects(all, now_ms, &mut out);
        out
    }

    fn alloc_tag(&mut self, now_ms: i64) -> u32 {
        self.next_tag = self.next_tag.wrapping_add(1).max(1);
        ((now_ms as u32) ^ (self.next_tag.wrapping_mul(0x9E37_79B9))).max(1)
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
                            let meta_changed = self.ingest_contact_message(
                                sender_prefix,
                                text,
                                timestamp,
                                snr,
                                path_len,
                                now_ms,
                                out,
                            );
                            self.enqueue_sync_next(now_ms, out);
                            if meta_changed {
                                (true, true)
                            } else {
                                out.push(SessionEffect::StateChanged);
                                (false, false)
                            }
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
                        let meta_changed = self.ingest_channel_message(
                            channel_index,
                            text,
                            timestamp,
                            snr,
                            path_len,
                            now_ms,
                            out,
                        );
                        self.enqueue_sync_next(now_ms, out);
                        if meta_changed {
                            (true, true)
                        } else {
                            out.push(SessionEffect::StateChanged);
                            (false, false)
                        }
                    }
                    Frame::ChannelData {
                        channel_index,
                        data_type,
                        data,
                        ..
                    } => {
                        if data_type == REACTION_DATA_TYPE {
                            if let Some(r) = decode_reaction(&data) {
                                let conv = channel_conversation(channel_index);
                                self.apply_reaction(&conv, &r.target, &r.emoji, &r.by, r.stamp, out);
                            }
                        }
                        self.enqueue_sync_next(now_ms, out);
                        (true, true)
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
            PendingOp::SendReaction => {
                out.push(SessionEffect::Log {
                    line: "reaction sent".into(),
                });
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
                repeat,
            } => {
                if let Some(info) = self.self_info.as_mut() {
                    info.frequency_khz = frequency_khz;
                    info.bandwidth_hz = bandwidth_hz;
                    info.spreading_factor = spreading_factor;
                    info.coding_rate = coding_rate;
                }
                if let (Some(rep), Some(dev)) = (repeat, self.device_info.as_mut()) {
                    dev.repeat_enabled = Some(rep);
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
            PendingOp::SetPathHashMode(mode) => {
                if let Some(dev) = self.device_info.as_mut() {
                    dev.path_hash_mode = Some(mode);
                }
                out.push(SessionEffect::Log {
                    line: format!("path hash mode updated: {mode}"),
                });
                (true, true)
            }
            PendingOp::SetOtherParams(params) => {
                if let Some(info) = self.self_info.as_mut() {
                    info.manual_add_contacts = params.manual_add_contacts;
                    info.telemetry_mode_base = params.telemetry_mode_base;
                    info.telemetry_mode_location = params.telemetry_mode_location;
                    info.telemetry_mode_environment = params.telemetry_mode_environment;
                    info.advert_loc_policy = params.advert_loc_policy;
                    info.multi_acks = params.multi_acks;
                }
                out.push(SessionEffect::Log {
                    line: "radio options updated".into(),
                });
                (true, true)
            }
            PendingOp::SetDefaultFloodScope(region) => {
                self.flood_region = region.clone();
                out.push(SessionEffect::Log {
                    line: match region {
                        Some(r) => format!("default region set: #{r}"),
                        None => "default region cleared (all mesh)".into(),
                    },
                });
                (true, true)
            }
            PendingOp::GetDefaultFloodScope => {
                if let Some(Frame::DefaultFloodScope { name, .. }) = frames.into_iter().next() {
                    self.flood_region = name.filter(|n| !n.is_empty());
                    return (true, true);
                }
                (false, false)
            }
            PendingOp::SetDevicePin(pin) => {
                if let Some(dev) = self.device_info.as_mut() {
                    dev.ble_pin = pin;
                }
                out.push(SessionEffect::Log {
                    line: format!("BLE PIN updated: {pin}"),
                });
                (true, true)
            }
            PendingOp::ExportPrivateKey => {
                if let Some(Frame::PrivateKey { key }) = frames.into_iter().next() {
                    self.exported_private_key = Some(to_hex(&key));
                    return (true, false);
                }
                (false, false)
            }
            PendingOp::ImportPrivateKey => {
                out.push(SessionEffect::Log {
                    line: "private key imported".into(),
                });
                (false, false)
            }
            PendingOp::FactoryReset => {
                out.push(SessionEffect::Log {
                    line: "factory reset sent".into(),
                });
                (false, false)
            }
            PendingOp::AddUpdateContact(rec) => {
                self.upsert_contact(rec, out);
                (true, true)
            }
            PendingOp::ShareContact(key) => {
                out.push(SessionEffect::Log {
                    line: format!("contact shared: {}", &key[..key.len().min(8)]),
                });
                (false, false)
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
            PendingOp::Logout { key } => {
                out.push(SessionEffect::Log {
                    line: format!("logged out from {}", &key[..key.len().min(8)]),
                });
                (false, false)
            }
            PendingOp::SendCli { key, entry_id } => {
                if let Some(list) = self.consoles.get_mut(&key) {
                    if let Some(entry) = list.iter_mut().rev().find(|e| e.id == entry_id) {
                        if entry.status == "waiting" {
                            entry.status = "sent".into();
                        }
                    }
                }
                (true, false)
            }
            PendingOp::RunOwnCli { key, entry_id, tag } => {
                let reply_text = frames.into_iter().find_map(|f| match f {
                    Frame::CliReply { text } => Some(text),
                    _ => None,
                });
                let prefix = format!("{tag}|");
                let clean = reply_text.map(|t| t.strip_prefix(&prefix).unwrap_or(&t).to_string());
                let mut updated = false;
                if let Some(entry) = self.own_console.iter_mut().rev().find(|e| e.id == entry_id) {
                    let masked = entry.command.contains("••");
                    let body = clean.clone().unwrap_or_else(|| "OK".into());
                    entry.reply = Some(if masked { mask_cli_reply(&body) } else { body });
                    entry.status = "done".into();
                    entry.error = None;
                    updated = true;
                }
                if let Some(ref self_key) = key {
                    if let Some(list) = self.consoles.get_mut(self_key) {
                        if let Some(entry) = list.iter_mut().rev().find(|e| e.id == entry_id) {
                            let masked = entry.command.contains("••");
                            let body = clean.unwrap_or_else(|| "OK".into());
                            entry.reply = Some(if masked { mask_cli_reply(&body) } else { body });
                            entry.status = "done".into();
                            entry.error = None;
                            updated = true;
                        }
                    }
                }
                (updated, updated)
            }
            PendingOp::SendTelemetryReq { target } => {
                out.push(SessionEffect::Log {
                    line: format!("telemetry requested: {}", &target[..target.len().min(8)]),
                });
                (false, false)
            }
            PendingOp::SendStatusReq { key } => {
                out.push(SessionEffect::Log {
                    line: format!("status requested: {}", &key[..key.len().min(8)]),
                });
                (false, false)
            }
            PendingOp::SendNeighboursReq { key, prefix_len } => {
                if let Some(Frame::Sent { ack_tag, .. }) = frames.into_iter().next() {
                    self.pending_binary.insert(ack_tag, (key, prefix_len));
                }
                (false, false)
            }
            PendingOp::SendTracePath { tag, path_hex } => {
                out.push(SessionEffect::Log {
                    line: format!("trace #{tag} sent ({path_hex})"),
                });
                (false, false)
            }
            PendingOp::SendPathDiscovery { key } => {
                out.push(SessionEffect::Log {
                    line: format!("path discovery sent to {}", &key[..key.len().min(8)]),
                });
                (false, false)
            }
            PendingOp::SendNodeDiscover { tag } => {
                out.push(SessionEffect::Log {
                    line: format!("who-hears discover #{tag} sent"),
                });
                (false, false)
            }
            PendingOp::GetStatsCore => {
                if let Some(Frame::StatsCore { uptime_secs, .. }) = frames.into_iter().next() {
                    self.own_stats.uptime_secs = Some(uptime_secs);
                    self.own_stats.at_ms = now_ms;
                    return (true, false);
                }
                (false, false)
            }
            PendingOp::GetStatsRadio => {
                if let Some(Frame::StatsRadio {
                    noise_floor,
                    last_rssi,
                    last_snr,
                    tx_air_secs,
                    rx_air_secs,
                }) = frames.into_iter().next()
                {
                    self.own_stats.noise_floor = Some(noise_floor);
                    self.own_stats.last_rssi = Some(last_rssi);
                    self.own_stats.last_snr = Some(last_snr);
                    self.own_stats.tx_air_secs = Some(tx_air_secs);
                    self.own_stats.rx_air_secs = Some(rx_air_secs);
                    self.own_stats.at_ms = now_ms;
                    return (true, false);
                }
                (false, false)
            }
            PendingOp::GetStatsPackets => {
                if let Some(Frame::StatsPackets {
                    recv,
                    sent,
                    recv_errors,
                    ..
                }) = frames.into_iter().next()
                {
                    self.own_stats.packets_recv = Some(recv);
                    self.own_stats.packets_sent = Some(sent);
                    self.own_stats.recv_errors = Some(recv_errors);
                    self.own_stats.at_ms = now_ms;
                    return (true, false);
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
            PendingOp::SendCli { key, entry_id } => {
                if let Some(list) = self.consoles.get_mut(&key) {
                    if let Some(entry) = list.iter_mut().rev().find(|e| e.id == entry_id) {
                        entry.status = if is_timeout { "timeout" } else { "failed" }.into();
                        entry.error = if is_timeout { None } else { Some(msg.clone()) };
                    }
                }
                out.push(SessionEffect::Log {
                    line: format!("CLI failed: {msg}"),
                });
                (true, true)
            }
            PendingOp::RunOwnCli { key, entry_id, .. } => {
                if let Some(entry) = self.own_console.iter_mut().rev().find(|e| e.id == entry_id) {
                    entry.status = if is_timeout { "timeout" } else { "failed" }.into();
                    entry.error = if is_timeout { None } else { Some(msg.clone()) };
                }
                if let Some(ref self_key) = key {
                    if let Some(list) = self.consoles.get_mut(self_key) {
                        if let Some(entry) = list.iter_mut().rev().find(|e| e.id == entry_id) {
                            entry.status = if is_timeout { "timeout" } else { "failed" }.into();
                            entry.error = if is_timeout { None } else { Some(msg.clone()) };
                        }
                    }
                }
                out.push(SessionEffect::Log {
                    line: format!("own CLI failed: {msg}"),
                });
                (true, true)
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
                server_time,
                permissions,
                firmware_level,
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
                        firmware_level,
                        server_time,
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
                        firmware_level: None,
                        server_time: None,
                        at_ms: now_ms,
                    },
                );
                (true, true)
            }
            Frame::TelemetryResponse {
                prefix, readings, ..
            } => {
                let target = if prefix.is_empty() || prefix.iter().all(|&b| b == 0) {
                    "self".to_string()
                } else {
                    let p_hex = to_hex(&prefix);
                    self.contacts
                        .keys()
                        .find(|k| k.starts_with(&p_hex))
                        .cloned()
                        .unwrap_or(p_hex)
                };
                self.telemetry.insert(
                    target,
                    TelemetryRecord {
                        readings,
                        at_ms: now_ms,
                    },
                );
                (true, false)
            }
            Frame::StatusResponse { prefix, raw } => {
                let p_hex = to_hex(&prefix);
                let target_key = self
                    .contacts
                    .keys()
                    .find(|k| k.starts_with(&p_hex))
                    .cloned()
                    .unwrap_or(p_hex);
                let is_room = self
                    .contacts
                    .get(&target_key)
                    .is_some_and(|c| c.kind == 3);
                if let Some(stats) = read_node_stats(&raw, is_room) {
                    self.node_stats.insert(
                        target_key,
                        NodeStatsRecord {
                            stats,
                            at_ms: now_ms,
                        },
                    );
                    return (true, false);
                }
                (false, false)
            }
            Frame::BinaryResponse { tag, data } => {
                if let Some((key, prefix_len)) = self.pending_binary.remove(&tag) {
                    if let Ok(page) = read_neighbours(&data, prefix_len) {
                        let rows = page
                            .neighbours
                            .into_iter()
                            .map(|n| NeighbourRecord {
                                prefix_hex: to_hex(&n.prefix),
                                heard_secs_ago: n.heard_secs_ago,
                                snr: n.snr,
                            })
                            .collect();
                        self.node_neighbours.insert(key, rows);
                        return (true, false);
                    }
                }
                (false, false)
            }
            Frame::TraceData {
                tag, hashes, snrs, ..
            } => {
                let path_hex = self.pending_trace_path.remove(&tag).unwrap_or_default();
                self.last_trace = Some(TraceRecord {
                    tag,
                    path_hex,
                    hashes_hex: to_hex(&hashes),
                    snrs,
                    at_ms: now_ms,
                });
                (true, false)
            }
            Frame::PathDiscoveryResponse {
                prefix,
                out_path_len,
                out_path,
                ..
            } => {
                let p_hex = to_hex(&prefix);
                if let Some(key) = self
                    .contacts
                    .keys()
                    .find(|k| k.starts_with(&p_hex))
                    .cloned()
                {
                    if let Some(contact) = self.contacts.get_mut(&key) {
                        contact.out_path_len = out_path_len;
                        contact.out_path = to_hex(&out_path);
                    }
                    return (true, true);
                }
                (false, false)
            }
            Frame::ControlData {
                snr, rssi, payload, ..
            } => {
                // Node Discover Response: [sub_type (0x90 | node_type), heard_us_i8_q4, tag_u32_le, pubkey(8 or 32 bytes)]
                // `snr_in` = how well the repeater heard US (`heardUs` in web); `snr_out` = how well WE heard it (`heardThem`).
                if payload.len() >= 14 && (payload[0] & 0xF0) == CTL_NODE_DISCOVER_RESP {
                    let node_type = payload[0] & 0x0F;
                    let snr_in = (payload[1] as i8) as f64 / 4.0;
                    let tag = u32::from_le_bytes([payload[2], payload[3], payload[4], payload[5]]);
                    if self.active_discover_tag == Some(tag) {
                        let raw_hex = to_hex(&payload[6..]);
                        let key_hex = self
                            .contacts
                            .keys()
                            .find(|k| k.starts_with(&raw_hex))
                            .cloned()
                            .unwrap_or(raw_hex);
                        if let Some(existing) = self
                            .discovered_nodes
                            .iter_mut()
                            .find(|h| h.key_hex == key_hex)
                        {
                            existing.snr_in = snr_in;
                            existing.snr_out = snr;
                            existing.rssi = rssi;
                            existing.at_ms = now_ms;
                        } else {
                            self.discovered_nodes.push(DiscoverHitRecord {
                                key_hex,
                                node_type,
                                snr_in,
                                snr_out: snr,
                                rssi,
                                at_ms: now_ms,
                            });
                        }
                        // Sort best-heard-us first, matching `WhoHears.tsx:38` (`b.heardUs - a.heardUs`).
                        self.discovered_nodes
                            .sort_by(|a, b| b.snr_in.total_cmp(&a.snr_in));
                        return (true, false);
                    }
                }
                (false, false)
            }
            Frame::LogRxData { snr, rssi, raw } => {
                let (route_type, payload_type, hops) = match parse_raw_packet(&raw) {
                    Some(pkt) => (pkt.route_type, pkt.payload_type, pkt.path.len()),
                    None => (0, 0, 0),
                };
                if self.air_packets.len() >= MAX_AIR_PACKETS {
                    self.air_packets.remove(0);
                }
                self.air_packets.push(AirPacketRecord {
                    at_ms: now_ms,
                    snr,
                    rssi,
                    route_type,
                    payload_type,
                    hops,
                    size: raw.len(),
                    raw_hex: to_hex(&raw),
                });
                (true, false)
            }
            Frame::ContactDeleted { public_key } => {
                let key = to_hex(&public_key);
                if self.contacts.remove(&key).is_some() {
                    return (true, true);
                }
                (false, false)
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

        let (fs_id, eff) = client.enqueue(RequestSpec::one(
            "getDefaultFloodScope",
            commands::get_default_flood_scope(),
            FrameKind::DefaultFloodScope,
        ));
        self.pending.insert(fs_id, PendingOp::GetDefaultFloodScope);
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
            list.iter_mut()
                .rev()
                .find(|e| e.status == "waiting" || e.status == "sent")
        };
        if let Some(entry) = matched {
            let masked = entry.command.contains("••");
            entry.reply = Some(if masked {
                mask_cli_reply(body)
            } else {
                body.to_string()
            });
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
    ) -> bool {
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
        if let Some(dr) = parse_direct_reaction(&text) {
            let by = sender_name.unwrap_or(prefix_hex);
            self.apply_reaction(&conversation, &dr.target, &dr.emoji, &by, timestamp, out);
            return true;
        }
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
            reactions: Vec::new(),
            attempt: 0,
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
        false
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
    ) -> bool {
        let conversation = channel_conversation(channel_index);
        let (sender_name, text) = match raw_text.split_once(": ") {
            Some((name, body)) if !name.is_empty() && name.len() <= 40 => {
                (Some(name.to_string()), body.to_string())
            }
            _ => (None, raw_text),
        };
        if let Some(tr) = parse_text_reaction(&text) {
            let by = sender_name.unwrap_or_else(|| "?".into());
            self.apply_reaction(&conversation, &tr.target, &tr.emoji, &by, timestamp, out);
            return true;
        }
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
            reactions: Vec::new(),
            attempt: 0,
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
        false
    }

    fn apply_reaction(
        &mut self,
        conversation: &str,
        target_hash: &[u8],
        emoji: &str,
        by: &str,
        stamp: u32,
        out: &mut Vec<SessionEffect>,
    ) {
        let Some(list) = self.messages.get_mut(conversation) else {
            return;
        };
        let Some(msg) = list
            .iter_mut()
            .rev()
            .find(|m| message_hash(&m.text, m.timestamp).as_slice() == target_hash)
        else {
            return;
        };
        msg.reactions.retain(|r| r.by != by);
        if !emoji.is_empty() {
            msg.reactions.push(ReactionRecord {
                emoji: emoji.to_string(),
                by: by.to_string(),
                stamp,
            });
            let is_mine = msg.direction == MessageDirection::Out;
            let me = self.self_info.as_ref().map(|s| s.name.as_str());
            if is_mine && me != Some(by) && self.focused.as_deref() != Some(conversation) {
                self.unread_reactions
                    .insert(conversation.to_string(), msg.id.clone());
            }
        }
        out.push(SessionEffect::MessageUpdated {
            message: msg.clone(),
        });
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
    for prefix in [
        "password ",
        "set guest.password ",
        "set prv.key ",
        "set wifi.pwd ",
    ] {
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
