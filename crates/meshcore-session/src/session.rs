//! Sans-IO MeshCore companion session state machine.
//!
//! Coordinates the handshake (`appStart` -> `deviceQuery` -> `setDeviceTime` ->
//! `getContacts` -> `getChannel` -> `syncNextMessage` -> `getBattAndStorage`),
//! incoming pushes (`MsgWaiting`, `SendConfirmed`, `NewAdvert`, `Advert`),
//! outgoing direct and channel messages, unread counters, and persistence
//! notifications. Zero I/O, zero threads, zero system clock.

use std::collections::{BTreeMap, HashMap, HashSet, VecDeque};

use meshcore_protocol::{
    airtime::AirtimeRadio,
    bytes::{from_hex, to_hex},
    codes::{
        ADV_TYPE_CHAT, CTL_NODE_DISCOVER_RESP, PUB_KEY_PREFIX_SIZE, REACTION_DATA_TYPE,
        STATS_TYPE_CORE, STATS_TYPE_PACKETS, STATS_TYPE_RADIO, TXT_TYPE_CLI_DATA, TXT_TYPE_PLAIN,
    },
    commands,
    frames::{
        read_neighbours, read_node_stats, Contact, DeviceInfo, Frame, NodeStats, SelfInfo,
    },
    lpp::LppReading,
    mcrs::{
        encode_send_peer_data_body, has_mcrs_cap, is_meshcore_rs_version, read_mcrs_info,
        read_peer_data_frame, read_peer_data_sent, McrsInfo, CAP_PEER_DATA, SUB_INFO,
        SUB_PEER_DATA_WAITING, SUB_SEND_PEER_DATA, SUB_SYNC_PEER_DATA,
    },
    packet::{parse_raw_packet, PAYLOAD_TYPE_ADVERT},
    reaction::{
        decode_reaction, direct_reaction_text, encode_reaction, message_hash,
        parse_direct_reaction, parse_text_reaction, Reaction,
    },
    region::{region_key, region_name},
};
use meshcore_domain::routing::{
    MapOverlay, NeighbourFilter, NeighbourRow, NeighbourSort, PingWay, RelayChoices,
    RoutingUiSnapshot,
};
use serde::{Deserialize, Serialize};

use crate::client::{ClientConfig, ClientEffect, ClientError, FrameKind, MeshCoreClient, RequestId, RequestSpec};
use crate::peer_data_guard::{
    peer_data_airtime_ms, PeerDataDeferReason, PeerDataGuard, PeerDataPolicy, PeerDataRouteStatus,
    PeerDataSendOptions, PeerDataSendResult, FALLBACK_AIRTIME_RADIO,
};
use crate::routing_engine::{
    RoutingCmd, RoutingCtx, RoutingEngine, RoutingStats, RoutingTimerToken,
};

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
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub path_since: Option<i64>,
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
            path_since: None,
        }
    }
}

#[derive(Clone, Debug, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RoutePolicyRecord {
    #[serde(default)]
    pub flood: bool,
    /// Encoded `"outPathLen:outPathHex"` of the last route written by hand.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub manual: Option<String>,
    /// Per-contact learned route expiration in minutes: `None` = follow default, `Some(0)` = never, `Some(m)` = m min.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub reset_after_min: Option<u32>,
}

#[derive(Clone, Debug, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RoutingConfigRecord {
    /// Default auto-reset in minutes for learned routes (conversations); `None` = never.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub reset_after_min: Option<u32>,
    /// Whether the default limit applies to repeaters and sensors too.
    #[serde(default)]
    pub nodes_too: bool,
    #[serde(default)]
    pub contacts: BTreeMap<String, RoutePolicyRecord>,
}

fn route_signature(out_path_len: u8, out_path_hex: &str) -> String {
    if out_path_len == 0xFF {
        return "none".to_string();
    }
    let hops = (out_path_len & 0x3F) as usize;
    if hops == 0 {
        return "0:".to_string();
    }
    let hash_bytes = (((out_path_len >> 6) & 0x03) as usize) + 1;
    let hex_len = hops * hash_bytes * 2;
    let prefix: String = out_path_hex
        .chars()
        .take(hex_len)
        .map(|c| c.to_ascii_lowercase())
        .collect();
    format!("{out_path_len}:{prefix}")
}

fn is_conversation_kind(kind: u8) -> bool {
    kind == 1 || kind == 3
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
    #[serde(default)]
    pub mine: bool,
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
    #[serde(default)]
    pub mcrs: Option<McrsInfo>,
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
    pub node_neighbours_meta: BTreeMap<String, NodeNeighboursMeta>,
    #[serde(default)]
    pub last_trace: Option<TraceRecord>,
    #[serde(default)]
    pub last_path_discovery: Option<PathDiscoveryRecord>,
    #[serde(default)]
    pub advert_paths: BTreeMap<String, AdvertPathRecord>,
    #[serde(default)]
    pub routing: RoutingConfigRecord,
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
            mcrs: None,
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
            node_neighbours_meta: BTreeMap::new(),
            last_trace: None,
            last_path_discovery: None,
            advert_paths: BTreeMap::new(),
            routing: RoutingConfigRecord::default(),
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

#[derive(Clone, Debug, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct NodeNeighboursMeta {
    pub total: u16,
    pub at_ms: i64,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct TraceRecord {
    pub tag: u32,
    pub path_hex: String,
    pub hashes_hex: String,
    pub snrs: Vec<f64>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub rtt_ms: Option<u32>,
    pub at_ms: i64,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PathDiscoveryRecord {
    pub key: String,
    pub out_path_len: u8,
    pub out_path: String,
    pub in_path_len: u8,
    pub in_path: String,
    pub changed: bool,
    pub kept: bool,
    pub at_ms: i64,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct AdvertPathRecord {
    pub key: String,
    pub received_at: u32,
    pub path_len: u8,
    pub path: String,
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
    #[serde(default)]
    pub flood: bool,
    #[serde(default)]
    pub path_hashes: Vec<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub origin_key: Option<String>,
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
    #[serde(default)]
    pub mcrs: Option<McrsInfo>,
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
    pub node_neighbours_meta: BTreeMap<String, NodeNeighboursMeta>,
    #[serde(default)]
    pub last_trace: Option<TraceRecord>,
    #[serde(default)]
    pub last_path_discovery: Option<PathDiscoveryRecord>,
    #[serde(default)]
    pub advert_paths: BTreeMap<String, AdvertPathRecord>,
    #[serde(default)]
    pub routing: RoutingConfigRecord,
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
            mcrs: None,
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
            node_neighbours_meta: BTreeMap::new(),
            last_trace: None,
            last_path_discovery: None,
            advert_paths: BTreeMap::new(),
            routing: RoutingConfigRecord::default(),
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
pub struct PeerDataPacketRecord {
    pub sender_prefix: String,
    pub app_id: u16,
    pub payload: Vec<u8>,
    pub timestamp: u32,
    pub snr: f64,
    pub hops: Option<usize>,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PeerDataDeliveryRecord {
    pub packet_id: String,
    pub app_id: u16,
    pub peer_prefix: String,
    pub status: String,
    pub attempt: u8,
    pub flood: Option<bool>,
    pub est_timeout_ms: Option<u32>,
    pub rtt_ms: Option<u32>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub retry_after_ms: Option<u32>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub reason: Option<String>,
    pub error: Option<String>,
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
    PeerDataReceived { packet: PeerDataPacketRecord },
    PeerDataDelivery { update: PeerDataDeliveryRecord },
    RoutingChanged,
    LinkBookLoadRequired { radio_key: String },
    LinkBookPersist { radio_key: String },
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
    SendReaction {
        conversation: String,
        message_id: String,
        prev_reactions: Vec<ReactionRecord>,
    },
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
    SendNeighboursReq { key: String, prefix_len: usize, offset: u16 },
    SendTracePath { tag: u32, path_hex: String },
    SendPathDiscovery { key: String },
    GetAdvertPath { key: String },
    SendNodeDiscover { tag: u32 },
    GetStatsCore,
    GetStatsRadio,
    GetStatsPackets,
    GetDefaultFloodScope,
    GetMcrsInfo,
    SyncPeerData,
    SendPeerData {
        packet_id: String,
        app_id: u16,
        peer_prefix: String,
        attempt: u8,
    },
}

const DEFAULT_APP_NAME: &str = "Ommesh";
const DEFAULT_MAX_CHANNELS: u8 = 8;
const MAX_AIR_PACKETS: usize = 80;
const CONSOLE_LIMIT: usize = 200;
const REACTION_WAIT_MS: i64 = 60_000;
const MAX_PENDING_REACTIONS: usize = 64;
const REACTION_REACH: usize = 200;
const MAX_SEEN_PEER_DATA: usize = 256;
const MAX_PEER_DATA_DEFERS: u8 = 6;

#[derive(Clone, Debug)]
enum TimerTarget {
    Client { req_id: RequestId, generation: u64 },
    PeerDataPump { peer_prefix: String },
    PeerDataRetry { peer_prefix: String, packet_id: String },
    Routing { token: RoutingTimerToken },
}

#[derive(Clone, Debug)]
struct OutboundPeerData {
    packet_id: String,
    app_id: u16,
    peer_prefix: String,
    prefix_bytes: [u8; PUB_KEY_PREFIX_SIZE],
    payload: Vec<u8>,
    payload_hex: String,
    replace_key: Option<String>,
    direct_only: bool,
    timestamp: u32,
    attempt: u8,
    max_attempts: u8,
    ack_tags: HashSet<u32>,
    last_flood: bool,
    last_ack_tag: u32,
    last_est_timeout_ms: u32,
    last_defer_reason: Option<PeerDataDeferReason>,
    defer_count: u8,
    retry_timer_id: Option<u64>,
    awaiting_send_reply: bool,
}

#[derive(Clone, Debug)]
struct PendingReaction {
    conversation: String,
    target: Vec<u8>,
    emoji: String,
    by: String,
    to: Option<String>,
    stamp: u32,
    replaces: bool,
    at_ms: i64,
}

pub struct MeshSession {
    app_name: String,
    client: Option<MeshCoreClient>,
    status: SessionStatus,
    self_info: Option<SelfInfoRecord>,
    device_info: Option<DeviceInfo>,
    mcrs: Option<McrsInfo>,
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
    node_neighbours_meta: BTreeMap<String, NodeNeighboursMeta>,
    last_trace: Option<TraceRecord>,
    last_path_discovery: Option<PathDiscoveryRecord>,
    advert_paths: BTreeMap<String, AdvertPathRecord>,
    routing: RoutingConfigRecord,
    discovered_nodes: Vec<DiscoverHitRecord>,
    air_packets: Vec<AirPacketRecord>,
    own_stats: OwnStatsRecord,
    flood_region: Option<String>,
    exported_private_key: Option<String>,
    pending_binary: HashMap<u32, (String, usize, u16)>,
    active_discover_tag: Option<u32>,
    pending_trace_path: HashMap<u32, (String, i64)>,
    focused: Option<String>,
    error: Option<String>,
    pending: HashMap<RequestId, PendingOp>,
    pending_acks: HashMap<u32, (String, String)>,
    peer_data_guard: PeerDataGuard,
    peer_data_in_flight: HashMap<String, OutboundPeerData>,
    peer_data_queues: HashMap<String, VecDeque<OutboundPeerData>>,
    peer_data_pump_timers: HashMap<String, u64>,
    seen_peer_data: VecDeque<String>,
    pending_reactions: Vec<PendingReaction>,
    reaction_stamp: u32,
    timers: HashMap<u64, TimerTarget>,
    timer_by_req_gen: HashMap<(RequestId, u64), u64>,
    routing_engine: RoutingEngine,
    routing_timers: HashMap<RoutingTimerToken, u64>,
    next_timer_id: u64,
    next_msg_seq: u64,
    next_tag: u32,
    cli_tag: u8,
    draining_messages: bool,
    draining_peer_data: bool,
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
            mcrs: None,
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
            node_neighbours_meta: BTreeMap::new(),
            last_trace: None,
            last_path_discovery: None,
            advert_paths: BTreeMap::new(),
            routing: RoutingConfigRecord::default(),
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
            peer_data_guard: PeerDataGuard::default(),
            peer_data_in_flight: HashMap::new(),
            peer_data_queues: HashMap::new(),
            peer_data_pump_timers: HashMap::new(),
            seen_peer_data: VecDeque::new(),
            pending_reactions: Vec::new(),
            reaction_stamp: 0,
            timers: HashMap::new(),
            timer_by_req_gen: HashMap::new(),
            routing_engine: RoutingEngine::new(),
            routing_timers: HashMap::new(),
            next_timer_id: 1,
            next_msg_seq: 1,
            next_tag: 1,
            cli_tag: 0x42,
            draining_messages: false,
            draining_peer_data: false,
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
            mcrs: meta.mcrs,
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
            node_neighbours_meta: meta.node_neighbours_meta,
            last_trace: meta.last_trace,
            last_path_discovery: meta.last_path_discovery,
            advert_paths: meta.advert_paths,
            routing: meta.routing,
            discovered_nodes: meta.discovered_nodes,
            air_packets: meta.air_packets,
            own_stats: meta.own_stats,
            flood_region: meta.flood_region,
            exported_private_key: meta.exported_private_key,
        });
    }

    pub fn restore(&mut self, snapshot: SessionSnapshot) {
        self.self_info = snapshot.self_info;
        if let Some(ref si) = self.self_info {
            self.routing_engine.on_self_key(&si.public_key);
        }
        self.device_info = snapshot.device_info;
        self.mcrs = snapshot.mcrs;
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
        self.node_neighbours_meta = snapshot.node_neighbours_meta;
        self.last_path_discovery = snapshot.last_path_discovery;
        self.advert_paths = snapshot.advert_paths;
        self.routing = snapshot.routing;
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
            mcrs: self.mcrs.clone(),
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
            node_neighbours_meta: self.node_neighbours_meta.clone(),
            last_trace: self.last_trace.clone(),
            last_path_discovery: self.last_path_discovery.clone(),
            advert_paths: self.advert_paths.clone(),
            routing: self.routing.clone(),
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
            mcrs: meta.mcrs,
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
            node_neighbours_meta: meta.node_neighbours_meta,
            last_trace: meta.last_trace,
            last_path_discovery: meta.last_path_discovery,
            advert_paths: meta.advert_paths,
            routing: meta.routing,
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
        self.drop_peer_data_queues("reconnecting", &mut out);
        self.cancel_all_timers(&mut out);
        self.pending.clear();
        self.mcrs = None;
        self.draining_messages = false;
        self.draining_peer_data = false;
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
        let drop_msg = reason
            .as_deref()
            .map(|r| format!("link dropped: {r}"))
            .unwrap_or_else(|| "disconnected".into());
        self.drop_peer_data_queues(&drop_msg, &mut out);
        self.cancel_all_timers(&mut out);
        self.pending.clear();
        self.mcrs = None;
        self.draining_messages = false;
        self.draining_peer_data = false;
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
        let Some(target) = self.timers.remove(&timer_id) else {
            return out;
        };
        match target {
            TimerTarget::Client { req_id, generation } => {
                self.timer_by_req_gen.remove(&(req_id, generation));
                let Some(client) = self.client.as_mut() else {
                    return out;
                };
                let client_effects = client.on_timeout(req_id, generation, now_ms);
                self.translate_client_effects(client_effects, now_ms, &mut out);
            }
            TimerTarget::PeerDataPump { peer_prefix } => {
                if self.peer_data_pump_timers.get(&peer_prefix) == Some(&timer_id) {
                    self.peer_data_pump_timers.remove(&peer_prefix);
                }
                self.pump_peer_data_queue(&peer_prefix, now_ms, &mut out);
            }
            TimerTarget::PeerDataRetry {
                peer_prefix,
                packet_id,
            } => {
                self.on_peer_data_retry_timer(&peer_prefix, &packet_id, timer_id, now_ms, &mut out);
            }
            TimerTarget::Routing { token } => {
                if self.routing_timers.get(&token) == Some(&timer_id) {
                    self.routing_timers.remove(&token);
                }
                let cmds = self.with_routing_engine(|eng, ctx, cmds| {
                    eng.on_timer(ctx, token, now_ms, cmds);
                });
                self.apply_routing_cmds(cmds, now_ms, &mut out);
            }
        }
        out
    }

    pub fn focus(&mut self, conversation: Option<String>) -> Vec<SessionEffect> {
        let mut out = Vec::new();
        let changed = self.focused != conversation;
        self.focused = conversation.clone();
        let mut cleared_conv: Option<String> = None;
        let mut cleared_react = false;
        if let Some(conv) = conversation {
            if self.unread.remove(&conv).is_some() {
                cleared_conv = Some(conv.clone());
            }
            if self.unread_reactions.remove(&conv).is_some() {
                cleared_react = true;
            }
        }
        if let Some(conv) = cleared_conv {
            out.push(SessionEffect::UnreadChanged {
                conversation: conv,
                count: 0,
            });
            if cleared_react {
                out.push(SessionEffect::PersistRequired);
            }
            out.push(SessionEffect::MetaChanged);
            out.push(SessionEffect::StateChanged);
        } else if cleared_react {
            out.push(SessionEffect::PersistRequired);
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
        out.extend(self.ensure_fresh_route_for(&key_hex, now_ms));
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
        let (id, client_effects) = client.enqueue_saving_ok("resetPath", cmd);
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
        let (id, client_effects) = client.enqueue_saving_ok("removeContact", cmd);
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

    /// Whether a message can take a reaction: channel on the radio or DM with a chat contact,
    /// and already gone out if it is ours.
    fn can_react_to(&self, conversation: &str, msg: &MessageRecord) -> bool {
        let open = if let Some(ch_str) = conversation.strip_prefix("ch:") {
            ch_str
                .parse::<u8>()
                .ok()
                .is_some_and(|idx| self.channels.contains_key(&idx))
        } else if let Some(key_hex) = conversation.strip_prefix("c:") {
            self.contacts
                .get(&key_hex.to_ascii_lowercase())
                .is_some_and(|c| c.kind == ADV_TYPE_CHAT)
        } else {
            false
        };
        if !open {
            return false;
        }
        msg.direction == MessageDirection::In
            || matches!(msg.status, MessageStatus::Sent | MessageStatus::Delivered)
    }

    /// Toggles or replaces our emoji reaction and transmits it over LoRa
    /// (`CMD_SEND_CHANNEL_DATA` datagram for channels, `TXT_TYPE_CLI_DATA` for direct chats).
    pub fn send_reaction(
        &mut self,
        conversation: &str,
        message_id: &str,
        emoji: &str,
        now_ms: i64,
    ) -> Vec<SessionEffect> {
        let mut out = Vec::new();
        if self.client.is_none() {
            out.push(SessionEffect::Log {
                line: "send_reaction: radio disconnected".into(),
            });
            return out;
        }
        let Some(me) = self
            .self_info
            .as_ref()
            .map(|s| s.name.clone())
            .filter(|s| !s.is_empty())
        else {
            out.push(SessionEffect::Log {
                line: "send_reaction: node name not loaded".into(),
            });
            return out;
        };

        let Some((target_hash, can_react, prev_reactions, existing_same)) = self
            .messages
            .get(conversation)
            .and_then(|list| list.iter().find(|m| m.id == message_id))
            .map(|msg| {
                let same = msg
                    .reactions
                    .iter()
                    .any(|r| (r.mine || r.by == me) && r.emoji == emoji);
                (
                    message_hash(&msg.text, msg.timestamp),
                    self.can_react_to(conversation, msg),
                    msg.reactions.clone(),
                    same,
                )
            })
        else {
            return out;
        };
        if !can_react {
            out.push(SessionEffect::Log {
                line: "send_reaction: this message cannot take a reaction".into(),
            });
            return out;
        }

        let now_sec = (now_ms / 1000).max(0) as u32;
        let stamp = now_sec.max(self.reaction_stamp.saturating_add(1));
        self.reaction_stamp = stamp;

        let wire_emoji = if existing_same || emoji.is_empty() {
            ""
        } else {
            emoji
        };

        let send_plan = if let Some(ch_str) = conversation.strip_prefix("ch:") {
            let Ok(ch_idx) = ch_str.parse::<u8>() else {
                return out;
            };
            let reaction = Reaction {
                target: target_hash.to_vec(),
                emoji: wire_emoji.to_string(),
                by: me.clone(),
                stamp,
            };
            let payload = match encode_reaction(&reaction) {
                Ok(p) => p,
                Err(err) => {
                    out.push(SessionEffect::Log {
                        line: format!("send_reaction: {err}"),
                    });
                    return out;
                }
            };
            let cmd = match commands::send_channel_data(
                ch_idx,
                REACTION_DATA_TYPE,
                &payload,
                None,
                1,
            ) {
                Ok(c) => c,
                Err(err) => {
                    out.push(SessionEffect::Log {
                        line: format!("send_reaction: {err}"),
                    });
                    return out;
                }
            };
            Some((true, cmd))
        } else if let Some(key_hex) = conversation.strip_prefix("c:") {
            let Ok(key_bytes) = from_hex(key_hex) else {
                return out;
            };
            if key_bytes.len() < PUB_KEY_PREFIX_SIZE {
                return out;
            }
            let body = direct_reaction_text(wire_emoji, &target_hash);
            let cmd = match commands::send_cli_command(
                &key_bytes[..PUB_KEY_PREFIX_SIZE],
                &body,
                stamp,
            ) {
                Ok(c) => c,
                Err(err) => {
                    out.push(SessionEffect::Log {
                        line: format!("send_reaction: {err}"),
                    });
                    return out;
                }
            };
            Some((false, cmd))
        } else {
            None
        };

        let Some((is_channel, cmd)) = send_plan else {
            return out;
        };

        if let Some(list) = self.messages.get_mut(conversation) {
            if let Some(msg) = list.iter_mut().find(|m| m.id == message_id) {
                msg.reactions.retain(|r| !(r.mine || r.by == me));
                if !wire_emoji.is_empty() {
                    msg.reactions.push(ReactionRecord {
                        emoji: wire_emoji.to_string(),
                        by: me,
                        stamp,
                        mine: true,
                    });
                }
                out.push(SessionEffect::MessageUpdated {
                    message: msg.clone(),
                });
            }
        }

        if let Some(client) = self.client.as_mut() {
            let (id, effs) = if is_channel {
                client.enqueue(RequestSpec::ok("sendChannelReaction", cmd))
            } else {
                client.enqueue_sent("sendDirectReaction", cmd, Some(0), now_ms)
            };
            self.pending.insert(
                id,
                PendingOp::SendReaction {
                    conversation: conversation.to_string(),
                    message_id: message_id.to_string(),
                    prev_reactions,
                },
            );
            self.translate_client_effects(effs, now_ms, &mut out);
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
            path_since: existing.as_ref().and_then(|c| c.path_since),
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
            path_since: Some(now_ms),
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
        self.set_contact_route(public_key_hex, out_path_len, out_path_hex, None, now_ms)
    }

    /// Writes a contact's outgoing route. When `learned_at` is `None`, marks the route as set by
    /// hand (never auto-forgotten, unpins flood). When `learned_at` is `Some(ts)`, writes it back
    /// as a learned route (used for Undo and detour auto-apply).
    pub fn set_contact_route(
        &mut self,
        public_key_hex: &str,
        out_path_len: u8,
        out_path_hex: &str,
        learned_at: Option<i64>,
        now_ms: i64,
    ) -> Vec<SessionEffect> {
        let key_hex = public_key_hex.to_ascii_lowercase();
        let Some(mut rec) = self.contacts.get(&key_hex).cloned() else {
            return Vec::new();
        };
        let trimmed = out_path_hex.trim();
        if !trimmed.bytes().all(|b| b.is_ascii_hexdigit()) || trimmed.len() % 2 != 0 {
            return Vec::new();
        }
        let capped_len = trimmed.len().min(128);
        let normalized_hex = trimmed[..capped_len].to_ascii_lowercase();
        let (normalized_len, mut padded_hex) = if out_path_len == 0xFF {
            (0xFFu8, String::with_capacity(128))
        } else {
            let hops = (out_path_len & 0x3F) as usize;
            let hash_size = (((out_path_len >> 6) & 0x03) as usize) + 1;
            let needed_bytes = hops * hash_size;
            if needed_bytes > 64 {
                return Vec::new();
            }
            let needed_hex = needed_bytes * 2;
            if normalized_hex.len() < needed_hex {
                return Vec::new();
            }
            let norm_len = if hops == 0 { 0u8 } else { out_path_len };
            let mut buf = String::with_capacity(128);
            buf.push_str(&normalized_hex[..needed_hex]);
            (norm_len, buf)
        };
        if padded_hex.len() < 128 {
            padded_hex.extend(std::iter::repeat_n('0', 128 - padded_hex.len()));
        }
        rec.out_path_len = normalized_len;
        rec.out_path = padded_hex;
        rec.last_mod = (now_ms / 1000).max(0) as u32;
        rec.path_since = if normalized_len == 0xFF {
            None
        } else {
            Some(learned_at.unwrap_or(now_ms))
        };
        if learned_at.is_none() {
            let sig = route_signature(normalized_len, &rec.out_path);
            let policy = self.routing.contacts.entry(key_hex.clone()).or_default();
            policy.flood = false;
            policy.manual = if normalized_len == 0xFF { None } else { Some(sig) };
            self.compact_route_policy(&key_hex);
        }
        self.push_contact_record(rec, now_ms)
    }

    /// Pins every message/request to this contact to flood, or lets routes be used again
    /// (restoring any route previously set by hand).
    pub fn set_flood_pinned(
        &mut self,
        public_key_hex: &str,
        flood: bool,
        now_ms: i64,
    ) -> Vec<SessionEffect> {
        let key_hex = public_key_hex.to_ascii_lowercase();
        let Some(contact) = self.contacts.get(&key_hex).cloned() else {
            return Vec::new();
        };
        {
            let policy = self.routing.contacts.entry(key_hex.clone()).or_default();
            policy.flood = flood;
        }
        self.compact_route_policy(&key_hex);
        let mut out = Vec::new();
        if flood {
            let mut rcmds = Vec::new();
            self.routing_engine.clear_ping(&key_hex, &mut rcmds);
            self.apply_routing_cmds(rcmds, now_ms, &mut out);
            if contact.out_path_len != 0xFF {
                out.extend(self.reset_contact_path(&key_hex, now_ms));
            }
        } else if let Some((path_len, padded)) = self.manual_route(&key_hex) {
            let mut restored = contact;
            restored.out_path_len = path_len;
            restored.out_path = padded;
            restored.path_since = Some(now_ms);
            restored.last_mod = (now_ms / 1000).max(0) as u32;
            out.extend(self.push_contact_record(restored, now_ms));
            return out;
        }
        out.push(SessionEffect::PersistRequired);
        out.push(SessionEffect::MetaChanged);
        out.push(SessionEffect::StateChanged);
        out
    }

    /// Switches a contact back to automatic learned routes: unpins flood, drops manual lock and
    /// per-contact time limit, and keeps any held route as newly learned.
    pub fn use_learned_routes(&mut self, public_key_hex: &str, now_ms: i64) -> Vec<SessionEffect> {
        let key_hex = public_key_hex.to_ascii_lowercase();
        let was_manual = self.is_route_manual(&key_hex);
        self.routing.contacts.remove(&key_hex);
        if was_manual {
            if let Some(c) = self.contacts.get_mut(&key_hex) {
                if c.out_path_len != 0xFF {
                    c.path_since = Some(now_ms);
                }
            }
        }
        let mut out = self.sweep_stale_routes(now_ms);
        out.push(SessionEffect::PersistRequired);
        out.push(SessionEffect::MetaChanged);
        out.push(SessionEffect::StateChanged);
        out
    }

    /// Sets per-contact learned route auto-reset:
    /// - `follow_default = true`: clear override (`reset_after_min = None`)
    /// - `follow_default = false, minutes = None | Some(0)`: never auto-reset (`Some(0)`)
    /// - `follow_default = false, minutes = Some(m)`: reset after `m` minutes
    pub fn set_route_reset(
        &mut self,
        public_key_hex: &str,
        minutes: Option<u32>,
        follow_default: bool,
        now_ms: i64,
    ) -> Vec<SessionEffect> {
        let key_hex = public_key_hex.to_ascii_lowercase();
        if !self.contacts.contains_key(&key_hex) {
            return Vec::new();
        }
        {
            let policy = self.routing.contacts.entry(key_hex.clone()).or_default();
            policy.reset_after_min = if follow_default {
                None
            } else {
                Some(minutes.unwrap_or(0))
            };
        }
        self.compact_route_policy(&key_hex);
        let mut out = self.sweep_stale_routes(now_ms);
        out.push(SessionEffect::PersistRequired);
        out.push(SessionEffect::MetaChanged);
        out.push(SessionEffect::StateChanged);
        out
    }

    /// Sets global learned route expiration defaults.
    pub fn set_routing_defaults(
        &mut self,
        reset_after_min: Option<u32>,
        nodes_too: bool,
        now_ms: i64,
    ) -> Vec<SessionEffect> {
        self.routing.reset_after_min = reset_after_min.filter(|&m| m > 0);
        self.routing.nodes_too = nodes_too;
        let mut out = self.sweep_stale_routes(now_ms);
        out.push(SessionEffect::PersistRequired);
        out.push(SessionEffect::MetaChanged);
        out.push(SessionEffect::StateChanged);
        out
    }

    /// Drops any learned routes that have exceeded their expiration time limit or are flood-pinned.
    pub fn sweep_stale_routes(&mut self, now_ms: i64) -> Vec<SessionEffect> {
        let stale_keys: Vec<String> = self
            .contacts
            .keys()
            .filter(|k| self.is_route_stale_or_pinned(k, now_ms))
            .cloned()
            .collect();
        let mut out = Vec::new();
        for key in stale_keys {
            out.extend(self.reset_contact_path(&key, now_ms));
        }
        out
    }

    fn compact_route_policy(&mut self, key_hex: &str) {
        let empty = self
            .routing
            .contacts
            .get(key_hex)
            .map(|p| !p.flood && p.manual.is_none() && p.reset_after_min.is_none())
            .unwrap_or(false);
        if empty {
            self.routing.contacts.remove(key_hex);
        }
    }

    fn is_flood_pinned(&self, key_hex: &str) -> bool {
        self.routing
            .contacts
            .get(key_hex)
            .map(|p| p.flood)
            .unwrap_or(false)
    }

    /// The route last written by hand for this contact, whatever the radio holds now;
    /// `None` while its flood is pinned or no manual route is configured.
    fn manual_route(&self, key_hex: &str) -> Option<(u8, String)> {
        let policy = self.routing.contacts.get(key_hex)?;
        if policy.flood {
            return None;
        }
        let manual = policy.manual.as_deref()?;
        if manual.is_empty() || manual == "none" {
            return None;
        }
        let (len_str, hex_part) = manual.split_once(':')?;
        let raw_path_len = len_str.parse::<u8>().ok()?;
        if raw_path_len == 0xFF {
            return None;
        }
        let hops = (raw_path_len & 0x3F) as usize;
        let path_len = if hops == 0 { 0 } else { raw_path_len };
        let trimmed = hex_part.trim();
        if !trimmed.bytes().all(|b| b.is_ascii_hexdigit()) || trimmed.len() % 2 != 0 {
            return None;
        }
        let mut padded = trimmed[..trimmed.len().min(128)].to_ascii_lowercase();
        if padded.len() < 128 {
            padded.extend(std::iter::repeat_n('0', 128 - padded.len()));
        }
        Some((path_len, padded))
    }

    fn is_route_manual(&self, key_hex: &str) -> bool {
        let Some(contact) = self.contacts.get(key_hex) else {
            return false;
        };
        if contact.out_path_len == 0xFF {
            return false;
        }
        let Some(manual) = self
            .routing
            .contacts
            .get(key_hex)
            .and_then(|p| p.manual.as_deref())
        else {
            return false;
        };
        let normalized_manual = if let Some((len_str, hex_part)) = manual.split_once(':') {
            if let Ok(len) = len_str.parse::<u8>() {
                route_signature(len, hex_part)
            } else {
                manual.to_string()
            }
        } else {
            manual.to_string()
        };
        normalized_manual == route_signature(contact.out_path_len, &contact.out_path)
    }

    fn effective_reset_min(&self, key_hex: &str) -> Option<u32> {
        if let Some(own) = self
            .routing
            .contacts
            .get(key_hex)
            .and_then(|p| p.reset_after_min)
        {
            return if own == 0 { None } else { Some(own) };
        }
        let contact = self.contacts.get(key_hex);
        let applies = contact
            .map(|c| self.routing.nodes_too || is_conversation_kind(c.kind))
            .unwrap_or(true);
        if applies {
            self.routing.reset_after_min.filter(|&m| m > 0)
        } else {
            None
        }
    }

    fn is_route_stale_or_pinned(&self, key_hex: &str, now_ms: i64) -> bool {
        let Some(contact) = self.contacts.get(key_hex) else {
            return false;
        };
        if contact.out_path_len == 0xFF {
            return false;
        }
        if self.is_flood_pinned(key_hex) {
            return true;
        }
        if self.is_route_manual(key_hex) {
            return false;
        }
        let Some(limit_min) = self.effective_reset_min(key_hex) else {
            return false;
        };
        let Some(since) = contact.path_since else {
            return false;
        };
        now_ms.saturating_sub(since) >= (limit_min as i64) * 60_000
    }

    fn ensure_fresh_route_for(&mut self, key_hex: &str, now_ms: i64) -> Vec<SessionEffect> {
        if self.is_route_stale_or_pinned(key_hex, now_ms) {
            self.reset_contact_path(key_hex, now_ms)
        } else {
            Vec::new()
        }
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
            let (id, effs) = client.enqueue_saving_ok("addUpdateContact", cmd);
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
        out.extend(self.ensure_fresh_route_for(&key_hex, now_ms));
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
                offset,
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
        self.send_trace_path_tagged(0, path_bytes, flags, now_ms)
    }

    pub fn send_trace_path_tagged(
        &mut self,
        requested_tag: u32,
        path_bytes: &[u8],
        flags: u8,
        now_ms: i64,
    ) -> Vec<SessionEffect> {
        let mut out = Vec::new();
        let tag = if requested_tag != 0 {
            requested_tag
        } else {
            self.alloc_tag(now_ms)
        };
        let auth = tag.wrapping_mul(2654435761);
        let cmd = commands::send_trace_path(tag, auth, flags, path_bytes);
        let path_hex = to_hex(path_bytes);
        let Some(client) = self.client.as_mut() else {
            return out;
        };
        let (id, effs) = client.enqueue(RequestSpec::one("sendTracePath", cmd, FrameKind::Sent));
        self.pending_trace_path
            .insert(tag, (path_hex.clone(), now_ms));
        self.pending
            .insert(id, PendingOp::SendTracePath { tag, path_hex });
        self.translate_client_effects(effs, now_ms, &mut out);
        out
    }

    pub fn get_advert_path(&mut self, public_key_hex: &str, now_ms: i64) -> Vec<SessionEffect> {
        let mut out = Vec::new();
        let key_hex = public_key_hex.to_ascii_lowercase();
        let Ok(pk) = from_hex(&key_hex) else {
            return out;
        };
        let Ok(cmd) = commands::get_advert_path(&pk) else {
            return out;
        };
        let Some(client) = self.client.as_mut() else {
            return out;
        };
        let (id, effs) = client.enqueue(RequestSpec::one(
            "getAdvertPath",
            cmd,
            FrameKind::AdvertPath,
        ));
        self.pending.insert(id, PendingOp::GetAdvertPath { key: key_hex });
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

    fn alloc_timer(&mut self, target: TimerTarget, millis: u64, out: &mut Vec<SessionEffect>) -> u64 {
        let timer_id = self.next_timer_id;
        self.next_timer_id += 1;
        self.timers.insert(timer_id, target);
        out.push(SessionEffect::SetTimer {
            timer_id,
            millis: millis.max(1),
        });
        timer_id
    }

    fn cancel_timer_id(&mut self, timer_id: u64, out: &mut Vec<SessionEffect>) {
        if let Some(target) = self.timers.remove(&timer_id) {
            if let TimerTarget::Client { req_id, generation } = target {
                self.timer_by_req_gen.remove(&(req_id, generation));
            }
            out.push(SessionEffect::CancelTimer { timer_id });
        }
    }

    fn cancel_all_timers(&mut self, out: &mut Vec<SessionEffect>) {
        let ids: Vec<u64> = self.timers.keys().copied().collect();
        self.timers.clear();
        self.timer_by_req_gen.clear();
        self.peer_data_pump_timers.clear();
        self.routing_timers.clear();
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
                    self.timers.insert(
                        timer_id,
                        TimerTarget::Client {
                            req_id: id,
                            generation,
                        },
                    );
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
                    let rec = SelfInfoRecord::from(&info);
                    let pk = rec.public_key.clone();
                    self.self_info = Some(rec);
                    if let Some(radio_key) = self.routing_engine.on_self_key(&pk) {
                        out.push(SessionEffect::LinkBookLoadRequired { radio_key });
                    }
                    self.status = SessionStatus::Syncing;
                    self.enqueue_after_app_start(now_ms, out);
                    return (true, true);
                }
                (false, false)
            }
            PendingOp::DeviceQuery => {
                if let Some(Frame::DeviceInfo { info }) = frames.into_iter().next() {
                    let max_channels = info.max_channels.clamp(1, 32);
                    let is_mcrs = is_meshcore_rs_version(Some(&info.firmware_version));
                    self.device_info = Some(info);
                    if is_mcrs {
                        if let Some(client) = self.client.as_mut() {
                            let (id, eff) = client.enqueue_mcrs(SUB_INFO, None);
                            self.pending.insert(id, PendingOp::GetMcrsInfo);
                            self.translate_client_effects(eff, now_ms, out);
                        }
                    }
                    self.enqueue_channels_and_sync(max_channels, now_ms, out);
                    return (true, true);
                }
                (false, false)
            }
            PendingOp::SetTime => (false, false),
            PendingOp::GetContacts => {
                let mut changed = false;
                let mut reset_flood_keys = Vec::new();
                let mut restore_manual = Vec::new();
                for frame in frames {
                    if let Frame::Contact { contact } = frame {
                        let rec = ContactRecord::from(&contact);
                        let key = rec.public_key.to_ascii_lowercase();
                        let should_drop = rec.out_path_len != 0xFF && self.is_flood_pinned(&key);
                        self.upsert_contact_at(rec, now_ms, out);
                        if should_drop {
                            reset_flood_keys.push(key);
                        } else if let Some((m_len, m_path)) = self.manual_route(&key) {
                            if let Some(current) = self.contacts.get(&key) {
                                if route_signature(current.out_path_len, &current.out_path)
                                    != route_signature(m_len, &m_path)
                                {
                                    let mut restored = current.clone();
                                    restored.out_path_len = m_len;
                                    restored.out_path = m_path;
                                    restored.path_since = Some(now_ms);
                                    restored.last_mod = (now_ms / 1000).max(0) as u32;
                                    restore_manual.push(restored);
                                }
                            }
                        }
                        changed = true;
                    }
                }
                for key in reset_flood_keys {
                    out.extend(self.reset_contact_path(&key, now_ms));
                }
                for restored in restore_manual {
                    out.extend(self.push_contact_record(restored, now_ms));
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
                        if txt_type == TXT_TYPE_CLI_DATA {
                            // A chat person sends no console replies: console data from one is a direct reaction.
                            let prefix_hex = to_hex(&sender_prefix);
                            let matched_chat = self
                                .contacts
                                .values()
                                .find(|c| c.public_key.starts_with(&prefix_hex))
                                .filter(|c| c.kind == ADV_TYPE_CHAT)
                                .cloned();
                            if let (Some(contact), Some(dr)) =
                                (matched_chat, parse_direct_reaction(&text))
                            {
                                let conv = contact_conversation(&contact.public_key);
                                let meta_changed = self.apply_reaction(
                                    &conv,
                                    &dr.target,
                                    &dr.emoji,
                                    &contact.name,
                                    None,
                                    timestamp,
                                    true,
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
                            } else {
                                self.ingest_cli_reply(sender_prefix, text, now_ms);
                                self.enqueue_sync_next(now_ms, out);
                                (true, true)
                            }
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
                        let mut meta_changed = false;
                        if data_type == REACTION_DATA_TYPE {
                            if let Some(r) = decode_reaction(&data) {
                                let conv = channel_conversation(channel_index);
                                meta_changed = self.apply_reaction(
                                    &conv,
                                    &r.target,
                                    &r.emoji,
                                    &r.by,
                                    None,
                                    r.stamp,
                                    true,
                                    now_ms,
                                    out,
                                );
                            }
                        }
                        self.enqueue_sync_next(now_ms, out);
                        if meta_changed {
                            (true, true)
                        } else {
                            out.push(SessionEffect::StateChanged);
                            (false, false)
                        }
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
            PendingOp::SendReaction { .. } => {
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
                    contact.path_since = None;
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
            PendingOp::SendNeighboursReq { key, prefix_len, offset } => {
                if let Some(Frame::Sent { ack_tag, .. }) = frames.into_iter().next() {
                    self.pending_binary.insert(ack_tag, (key, prefix_len, offset));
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
            PendingOp::GetAdvertPath { key } => {
                if let Some(Frame::AdvertPath {
                    received_at,
                    path_len,
                    path,
                }) = frames.into_iter().next()
                {
                    let rec = AdvertPathRecord {
                        key: key.clone(),
                        received_at,
                        path_len,
                        path: to_hex(&path),
                        at_ms: now_ms,
                    };
                    self.advert_paths.insert(key, rec.clone());
                    let cmds = self.with_routing_engine(|eng, ctx, cmds| {
                        eng.on_advert_path(ctx, &rec, now_ms, cmds);
                    });
                    self.apply_routing_cmds(cmds, now_ms, out);
                    return (true, false);
                }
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
            PendingOp::GetMcrsInfo => {
                if let Some(Frame::Mcrs { payload, .. }) = frames.into_iter().next() {
                    if let Some(info) = read_mcrs_info(&payload) {
                        let supports_pd = has_mcrs_cap(Some(&info), CAP_PEER_DATA);
                        self.mcrs = Some(info);
                        if supports_pd && !self.draining_peer_data {
                            self.draining_peer_data = true;
                            self.enqueue_sync_peer_data(now_ms, out);
                        }
                        return (true, true);
                    }
                }
                (false, false)
            }
            PendingOp::SyncPeerData => {
                if let Some(Frame::Mcrs { payload, .. }) = frames.into_iter().next() {
                    if let Some(pdf) = read_peer_data_frame(&payload) {
                        let sender_prefix = to_hex(&pdf.sender_prefix);
                        let dedup_key = format!(
                            "{sender_prefix}:{}:{}:{}",
                            pdf.app_id,
                            pdf.timestamp,
                            to_hex(&pdf.payload)
                        );
                        if !self.seen_peer_data.iter().any(|k| k == &dedup_key) {
                            self.seen_peer_data.push_back(dedup_key);
                            while self.seen_peer_data.len() > MAX_SEEN_PEER_DATA {
                                self.seen_peer_data.pop_front();
                            }
                            let mirrored = self
                                .self_info
                                .as_ref()
                                .map(|s| s.public_key.starts_with(&sender_prefix))
                                .unwrap_or(false);
                            if !mirrored {
                                // Enforce RX→TX turnaround so synchronous mini-app auto-replies
                                // never collide on-air with the radio's own ACK / PATH+ACK.
                                self.peer_data_guard.record_peer_rx(&sender_prefix, now_ms);
                            }
                            out.push(SessionEffect::PeerDataReceived {
                                packet: PeerDataPacketRecord {
                                    sender_prefix,
                                    app_id: pdf.app_id,
                                    payload: pdf.payload,
                                    timestamp: pdf.timestamp,
                                    snr: pdf.snr,
                                    hops: pdf.hops,
                                },
                            });
                        }
                        self.enqueue_sync_peer_data(now_ms, out);
                        return (false, false);
                    }
                }
                self.draining_peer_data = false;
                (false, false)
            }
            PendingOp::SendPeerData {
                packet_id,
                app_id,
                peer_prefix,
                attempt,
            } => {
                if let Some(Frame::Mcrs { payload, .. }) = frames.into_iter().next() {
                    if let Some(sent) = read_peer_data_sent(&payload) {
                        self.on_peer_data_sent_reply(
                            &peer_prefix,
                            &packet_id,
                            app_id,
                            attempt,
                            sent.flood,
                            sent.ack_tag,
                            sent.est_timeout_ms,
                            now_ms,
                            out,
                        );
                        return (false, false);
                    }
                }
                self.on_peer_data_send_failed(
                    &peer_prefix,
                    &packet_id,
                    app_id,
                    attempt,
                    "malformed peerData reply".into(),
                    now_ms,
                    out,
                );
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
                    let mut rcmds = Vec::new();
                    self.routing_engine.on_message_status(
                        &conversation,
                        &message_id,
                        MessageStatus::Failed,
                        now_ms,
                        &mut rcmds,
                    );
                    self.apply_routing_cmds(rcmds, now_ms, out);
                }
                (false, false)
            }
            PendingOp::SendReaction {
                conversation,
                message_id,
                prev_reactions,
            } => {
                if let Some(list) = self.messages.get_mut(&conversation) {
                    if let Some(m) = list.iter_mut().rev().find(|m| m.id == message_id) {
                        m.reactions = prev_reactions;
                        out.push(SessionEffect::MessageUpdated { message: m.clone() });
                        out.push(SessionEffect::StateChanged);
                    }
                }
                out.push(SessionEffect::Log {
                    line: format!("reaction failed: {msg}"),
                });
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
            PendingOp::SyncPeerData => {
                self.draining_peer_data = false;
                (false, false)
            }
            PendingOp::SendPeerData {
                packet_id,
                app_id,
                peer_prefix,
                attempt,
            } => {
                self.on_peer_data_send_failed(
                    &peer_prefix,
                    &packet_id,
                    app_id,
                    attempt,
                    msg,
                    now_ms,
                    out,
                );
                (false, false)
            }
            PendingOp::GetMcrsInfo => (false, false),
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
                if self.confirm_peer_data_ack(ack_tag, round_trip_ms, now_ms, out) {
                    return (false, false);
                }
                if let Some((conv, msg_id)) = self.pending_acks.remove(&ack_tag) {
                    if let Some(list) = self.messages.get_mut(&conv) {
                        if let Some(msg) = list.iter_mut().rev().find(|m| m.id == msg_id) {
                            msg.status = MessageStatus::Delivered;
                            msg.round_trip_ms = Some(round_trip_ms);
                            let updated = msg.clone();
                            out.push(SessionEffect::MessageUpdated { message: updated });
                            out.push(SessionEffect::StateChanged);
                            let mut rcmds = Vec::new();
                            self.routing_engine.on_message_status(
                                &conv,
                                &msg_id,
                                MessageStatus::Delivered,
                                now_ms,
                                &mut rcmds,
                            );
                            self.apply_routing_cmds(rcmds, now_ms, out);
                            return (false, false);
                        }
                    }
                }
                let mut delivered_fallback: Option<(String, String)> = None;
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
                        delivered_fallback = Some((updated.conversation.clone(), updated.id.clone()));
                        out.push(SessionEffect::MessageUpdated { message: updated });
                        out.push(SessionEffect::StateChanged);
                        break;
                    }
                }
                if let Some((conv, msg_id)) = delivered_fallback {
                    let mut rcmds = Vec::new();
                    self.routing_engine.on_message_status(
                        &conv,
                        &msg_id,
                        MessageStatus::Delivered,
                        now_ms,
                        &mut rcmds,
                    );
                    self.apply_routing_cmds(rcmds, now_ms, out);
                    return (false, false);
                }
                (false, false)
            }
            Frame::NewAdvert { contact } => {
                let rec = ContactRecord::from(&contact);
                self.upsert_contact_at(rec, now_ms, out);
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
                if let Some((key, prefix_len, offset)) = self.pending_binary.remove(&tag) {
                    if let Ok(page) = read_neighbours(&data, prefix_len) {
                        let rows: Vec<NeighbourRecord> = page
                            .neighbours
                            .into_iter()
                            .map(|n| NeighbourRecord {
                                prefix_hex: to_hex(&n.prefix),
                                heard_secs_ago: n.heard_secs_ago,
                                snr: n.snr,
                            })
                            .collect();
                        if offset == 0 {
                            self.node_neighbours.insert(key.clone(), rows);
                        } else {
                            let existing = self.node_neighbours.entry(key.clone()).or_default();
                            for row in rows {
                                if let Some(slot) = existing
                                    .iter_mut()
                                    .find(|e| e.prefix_hex == row.prefix_hex)
                                {
                                    *slot = row;
                                } else {
                                    existing.push(row);
                                }
                            }
                        }
                        let count_now = self
                            .node_neighbours
                            .get(&key)
                            .map(|v| v.len())
                            .unwrap_or(0);
                        self.node_neighbours_meta.insert(
                            key.clone(),
                            NodeNeighboursMeta {
                                total: page.total,
                                at_ms: now_ms,
                            },
                        );
                        let mut rcmds = Vec::new();
                        self.routing_engine.on_neighbours_page(
                            &key,
                            count_now,
                            page.total as usize,
                            &mut rcmds,
                        );
                        self.apply_routing_cmds(rcmds, now_ms, out);
                        return (true, false);
                    }
                }
                (false, false)
            }
            Frame::TraceData {
                tag, hashes, snrs, ..
            } => {
                let (path_hex, sent_at) = self
                    .pending_trace_path
                    .remove(&tag)
                    .unwrap_or_else(|| (String::new(), now_ms));
                let rtt_ms = Some(now_ms.saturating_sub(sent_at).max(0) as u32);
                let rec = TraceRecord {
                    tag,
                    path_hex,
                    hashes_hex: to_hex(&hashes),
                    snrs,
                    rtt_ms,
                    at_ms: now_ms,
                };
                self.last_trace = Some(rec.clone());
                let cmds = self.with_routing_engine(|eng, ctx, cmds| {
                    eng.on_trace(ctx, &rec, now_ms, cmds);
                });
                self.apply_routing_cmds(cmds, now_ms, out);
                (true, false)
            }
            Frame::PathDiscoveryResponse {
                prefix,
                out_path_len,
                out_path,
                in_path_len,
                in_path,
            } => {
                let p_hex = to_hex(&prefix);
                if let Some(key) = self
                    .contacts
                    .keys()
                    .find(|k| k.starts_with(&p_hex))
                    .cloned()
                {
                    let out_hex = to_hex(&out_path);
                    let in_hex = to_hex(&in_path);
                    let new_sig = route_signature(out_path_len, &out_hex);
                    let prev_sig = self
                        .contacts
                        .get(&key)
                        .map(|c| route_signature(c.out_path_len, &c.out_path))
                        .unwrap_or_else(|| "none".to_string());
                    let changed = new_sig != prev_sig;
                    let kept = !self.is_flood_pinned(&key) && self.manual_route(&key).is_none();
                    if kept {
                        if changed {
                            if let Some(mut updated) = self.contacts.get(&key).cloned() {
                                let mut padded = out_hex.clone();
                                if padded.len() < 128 {
                                    padded.extend(std::iter::repeat_n('0', 128 - padded.len()));
                                }
                                updated.out_path_len = out_path_len;
                                updated.out_path = padded;
                                updated.path_since = if out_path_len == 0xFF {
                                    None
                                } else {
                                    Some(now_ms)
                                };
                                updated.last_mod = (now_ms / 1000).max(0) as u32;
                                out.extend(self.push_contact_record(updated, now_ms));
                            }
                        } else if let Some(contact) = self.contacts.get_mut(&key) {
                            contact.path_since = if out_path_len == 0xFF {
                                None
                            } else {
                                Some(now_ms)
                            };
                        }
                    } else if self.is_flood_pinned(&key) {
                        out.extend(self.reset_contact_path(&key, now_ms));
                    }
                    let rec = PathDiscoveryRecord {
                        key,
                        out_path_len,
                        out_path: out_hex,
                        in_path_len,
                        in_path: in_hex,
                        changed,
                        kept,
                        at_ms: now_ms,
                    };
                    self.last_path_discovery = Some(rec.clone());
                    let mut rcmds = Vec::new();
                    self.routing_engine
                        .on_path_discovery(&rec, now_ms, &mut rcmds);
                    self.apply_routing_cmds(rcmds, now_ms, out);
                    return (true, kept);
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
                                key_hex: key_hex.clone(),
                                node_type,
                                snr_in,
                                snr_out: snr,
                                rssi,
                                at_ms: now_ms,
                            });
                        }
                        let mut rcmds = Vec::new();
                        self.routing_engine
                            .on_discover_hit(&key_hex, snr_in, snr, now_ms, &mut rcmds);
                        self.apply_routing_cmds(rcmds, now_ms, out);
                        // Sort best-heard-us first, matching `WhoHears.tsx:38` (`b.heardUs - a.heardUs`).
                        self.discovered_nodes
                            .sort_by(|a, b| b.snr_in.total_cmp(&a.snr_in));
                        return (true, false);
                    }
                }
                (false, false)
            }
            Frame::LogRxData { snr, rssi, raw } => {
                let radio = self.peer_data_radio();
                self.peer_data_guard.record_channel_rx(raw.len(), now_ms, radio);
                let (route_type, payload_type, hops, flood, path_hashes, origin_key) =
                    match parse_raw_packet(&raw) {
                        Some(pkt) => {
                            let origin = if pkt.payload_type == PAYLOAD_TYPE_ADVERT
                                && pkt.payload.len() >= 32
                            {
                                Some(to_hex(&pkt.payload[..32]))
                            } else {
                                None
                            };
                            (
                                pkt.route_type,
                                pkt.payload_type,
                                pkt.path.len(),
                                pkt.flood,
                                pkt.path,
                                origin,
                            )
                        }
                        None => (0, 0, 0, false, Vec::new(), None),
                    };
                if self.air_packets.len() >= MAX_AIR_PACKETS {
                    self.air_packets.remove(0);
                }
                let pkt_rec = AirPacketRecord {
                    at_ms: now_ms,
                    snr,
                    rssi,
                    route_type,
                    payload_type,
                    hops,
                    size: raw.len(),
                    raw_hex: to_hex(&raw),
                    flood,
                    path_hashes,
                    origin_key,
                };
                let self_pk = self.self_info.as_ref().map(|s| s.public_key.as_str());
                let mut rcmds = Vec::new();
                self.routing_engine
                    .on_air_packet(&pkt_rec, self_pk, &mut rcmds);
                self.air_packets.push(pkt_rec);
                self.apply_routing_cmds(rcmds, now_ms, out);
                (true, false)
            }
            Frame::ContactDeleted { public_key } => {
                let key = to_hex(&public_key);
                if self.contacts.remove(&key).is_some() {
                    return (true, true);
                }
                (false, false)
            }
            Frame::McrsPush { sub, .. } if sub == SUB_PEER_DATA_WAITING => {
                if self.status != SessionStatus::Connecting && !self.draining_peer_data {
                    self.draining_peer_data = true;
                    self.enqueue_sync_peer_data(now_ms, out);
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

    fn enqueue_sync_peer_data(&mut self, now_ms: i64, out: &mut Vec<SessionEffect>) {
        let Some(client) = self.client.as_mut() else {
            return;
        };
        let (id, eff) = client.enqueue_mcrs(SUB_SYNC_PEER_DATA, None);
        self.pending.insert(id, PendingOp::SyncPeerData);
        self.translate_client_effects(eff, now_ms, out);
    }

    pub fn set_peer_data_policy(&mut self, policy: PeerDataPolicy) {
        self.peer_data_guard.set_policy(policy);
    }

    fn peer_data_radio(&self) -> AirtimeRadio {
        if let Some(self_info) = self.self_info.as_ref() {
            if self_info.bandwidth_hz > 0
                && self_info.spreading_factor > 0
                && self_info.coding_rate > 0
            {
                return AirtimeRadio {
                    bandwidth_hz: self_info.bandwidth_hz as f64,
                    spreading_factor: self_info.spreading_factor,
                    coding_rate: self_info.coding_rate,
                };
            }
        }
        FALLBACK_AIRTIME_RADIO
    }

    fn contact_by_prefix(&self, short_prefix: &str) -> Option<&ContactRecord> {
        self.contacts
            .values()
            .find(|c| c.public_key.starts_with(short_prefix))
    }

    fn peer_data_hash_size(contact: Option<&ContactRecord>) -> usize {
        match contact {
            Some(c) if c.out_path_len != 0xFF => ((c.out_path_len >> 6) as usize) + 1,
            _ => 2,
        }
    }

    fn peer_data_hops(contact: Option<&ContactRecord>) -> Option<u8> {
        match contact {
            Some(c) if c.out_path_len != 0xFF => Some(c.out_path_len & 0x3F),
            _ => None,
        }
    }

    fn estimate_peer_data_airtime(&self, contact: Option<&ContactRecord>, payload_len: usize) -> f64 {
        let hops = Self::peer_data_hops(contact).unwrap_or(0) as usize;
        peer_data_airtime_ms(
            payload_len,
            hops,
            Self::peer_data_hash_size(contact),
            self.peer_data_radio(),
        )
    }

    fn estimate_peer_data_timeout(&self, contact: Option<&ContactRecord>, payload_len: usize) -> u32 {
        let hops = Self::peer_data_hops(contact);
        let airtime = self.estimate_peer_data_airtime(contact, payload_len);
        let est = match hops {
            None => self
                .peer_data_guard
                .ack_timeout_ms((500.0 + 16.0 * airtime).round() as u64, true),
            Some(h) => self.peer_data_guard.ack_timeout_ms(
                (500.0 + ((h as f64) + 1.0) * 6.0 * airtime).round() as u64,
                false,
            ),
        };
        est.min(u32::MAX as u64) as u32
    }

    fn normalize_peer_prefix(peer_prefix_hex: &str) -> Result<([u8; PUB_KEY_PREFIX_SIZE], String), String> {
        let prefix_clean = peer_prefix_hex.trim().to_ascii_lowercase();
        let prefix_bytes = from_hex(&prefix_clean).map_err(|e| e.0)?;
        if prefix_bytes.len() < PUB_KEY_PREFIX_SIZE {
            return Err(format!(
                "peer prefix must be at least {} hex chars",
                PUB_KEY_PREFIX_SIZE * 2
            ));
        }
        let mut arr = [0u8; PUB_KEY_PREFIX_SIZE];
        arr.copy_from_slice(&prefix_bytes[..PUB_KEY_PREFIX_SIZE]);
        let short_prefix = to_hex(&arr);
        Ok((arr, short_prefix))
    }

    /// Returns the current route, queue, flood-cooldown and airtime status for a peer.
    pub fn peer_data_route_status(
        &self,
        peer_prefix_hex: &str,
        now_ms: i64,
    ) -> Option<PeerDataRouteStatus> {
        let (_, short_prefix) = Self::normalize_peer_prefix(peer_prefix_hex).ok()?;
        let contact = self.contact_by_prefix(&short_prefix)?;
        let hops = Self::peer_data_hops(Some(contact));
        let manual = self.is_route_manual(&contact.public_key);
        let is_flood = hops.is_none();
        let mode = if is_flood { "flood" } else { "direct" }.to_string();
        let healthy = !is_flood
            && (manual || hops.unwrap_or(0) <= self.peer_data_guard.policy().max_direct_hops);
        let queued_count = (if self.peer_data_in_flight.contains_key(&short_prefix) {
            1
        } else {
            0
        }) + self
            .peer_data_queues
            .get(&short_prefix)
            .map(|q| q.len())
            .unwrap_or(0);
        let sample_airtime = self.estimate_peer_data_airtime(Some(contact), 24);
        let channel_busy = self.peer_data_guard.is_channel_busy(now_ms);
        let airtime_wait_ms = self
            .peer_data_guard
            .airtime_wait_ms(sample_airtime, now_ms)
            .max(if channel_busy {
                self.peer_data_guard.policy().rx_busy_defer_ms
            } else {
                0
            });
        Some(PeerDataRouteStatus {
            contact_key: contact.public_key.clone(),
            peer_prefix: short_prefix.clone(),
            mode,
            hops,
            manual,
            healthy,
            flood_cooldown_remaining_ms: self
                .peer_data_guard
                .flood_cooldown_remaining_ms(&short_prefix, now_ms),
            queued_count: queued_count as u32,
            airtime_wait_ms,
            channel_busy,
        })
    }

    /// Cancels queued (not yet transmitted) peerData packets for `(peer_prefix, app_id)`,
    /// optionally filtered by `replace_key`.
    pub fn cancel_peer_data(
        &mut self,
        peer_prefix_hex: &str,
        app_id: u16,
        replace_key: Option<&str>,
    ) -> (u32, Vec<SessionEffect>) {
        let mut out = Vec::new();
        let Ok((_, short_prefix)) = Self::normalize_peer_prefix(peer_prefix_hex) else {
            return (0, out);
        };
        let Some(mut queue) = self.peer_data_queues.remove(&short_prefix) else {
            return (0, out);
        };
        let mut kept = VecDeque::with_capacity(queue.len());
        let mut removed = 0u32;
        while let Some(item) = queue.pop_front() {
            let key_matches = match replace_key {
                Some(rk) => item.replace_key.as_deref() == Some(rk),
                None => true,
            };
            if item.app_id == app_id && key_matches {
                removed += 1;
                out.push(SessionEffect::PeerDataDelivery {
                    update: PeerDataDeliveryRecord {
                        packet_id: item.packet_id,
                        app_id: item.app_id,
                        peer_prefix: item.peer_prefix,
                        status: "replaced".into(),
                        attempt: item.attempt,
                        flood: None,
                        est_timeout_ms: None,
                        rtt_ms: None,
                        retry_after_ms: None,
                        reason: None,
                        error: None,
                    },
                });
            } else {
                kept.push_back(item);
            }
        }
        if kept.is_empty() {
            self.clear_peer_data_pump_timer(&short_prefix, &mut out);
        } else {
            self.peer_data_queues.insert(short_prefix, kept);
        }
        (removed, out)
    }

    /// Sends an MCRS v2 binary P2P datagram (`CMD_MCRS` / `MCRS_SUB_SEND_PEER_DATA`)
    /// with default safe options (`retry = true`, guarded queue, turnaround, cooldown, airtime budget).
    pub fn send_peer_data(
        &mut self,
        peer_prefix_hex: &str,
        app_id: u16,
        payload: &[u8],
        _attempt: u8,
        now_ms: i64,
    ) -> Result<(String, Vec<SessionEffect>), String> {
        let (res, effects) = self.send_peer_data_with_options(
            peer_prefix_hex,
            app_id,
            payload,
            PeerDataSendOptions::default(),
            now_ms,
        )?;
        Ok((res.packet_id, effects))
    }

    /// Sends an encrypted, ACK-confirmed binary P2P datagram to a peer over MCRS v2,
    /// enforcing per-peer FIFO serialization (`in-flight = 1`), RX→TX turnaround pauses,
    /// global airtime/rate budgeting, channel-busy deferral, flood payload limits,
    /// manual-route preservation, and per-peer flood cooldowns.
    pub fn send_peer_data_with_options(
        &mut self,
        peer_prefix_hex: &str,
        app_id: u16,
        payload: &[u8],
        options: PeerDataSendOptions,
        now_ms: i64,
    ) -> Result<(PeerDataSendResult, Vec<SessionEffect>), String> {
        if self.client.is_none() {
            return Err("not connected".into());
        }
        if !has_mcrs_cap(self.mcrs.as_ref(), CAP_PEER_DATA) {
            return Err("connected radio does not support MCRS v2 peer data".into());
        }
        let (prefix_bytes, short_prefix) = Self::normalize_peer_prefix(peer_prefix_hex)?;
        // Validate payload length early using the protocol encoder.
        let unix_secs = (now_ms / 1000).max(0) as u32;
        encode_send_peer_data_body(&prefix_bytes, app_id, payload, 0, unix_secs)
            .map_err(|e| e.0)?;

        let contact = self.contact_by_prefix(&short_prefix).cloned();
        let is_flood_route = contact
            .as_ref()
            .map(|c| c.out_path_len == 0xFF)
            .unwrap_or(true);
        let policy = self.peer_data_guard.policy().clone();

        if is_flood_route && options.direct_only {
            return Err("direct route required; no path to peer".into());
        }
        if is_flood_route && payload.len() > policy.max_flood_payload_bytes {
            return Err(format!(
                "payload too large for flood ({} B > {} B); direct route required",
                payload.len(),
                policy.max_flood_payload_bytes
            ));
        }

        let payload_hex = to_hex(payload);

        // Coalesce identical payload already in-flight for this peer.
        if let Some(in_flight) = self.peer_data_in_flight.get(&short_prefix) {
            if in_flight.app_id == app_id && in_flight.payload_hex == payload_hex {
                return Ok((
                    PeerDataSendResult {
                        packet_id: in_flight.packet_id.clone(),
                        flood: in_flight.last_flood,
                        ack_tag: in_flight.last_ack_tag,
                        est_timeout_ms: in_flight.last_est_timeout_ms,
                        queued: false,
                        coalesced: true,
                    },
                    Vec::new(),
                ));
            }
        }

        // Coalesce identical payload already queued for this peer.
        if let Some(queue) = self.peer_data_queues.get(&short_prefix) {
            if let Some(dup) = queue
                .iter()
                .find(|item| item.app_id == app_id && item.payload_hex == payload_hex)
            {
                let est = self.estimate_peer_data_timeout(contact.as_ref(), payload.len());
                return Ok((
                    PeerDataSendResult {
                        packet_id: dup.packet_id.clone(),
                        flood: is_flood_route,
                        ack_tag: 0,
                        est_timeout_ms: est,
                        queued: true,
                        coalesced: true,
                    },
                    Vec::new(),
                ));
            }
        }

        let mut out = Vec::new();
        let packet_id = format!("pd-{}", self.next_msg_seq);
        self.next_msg_seq += 1;
        let max_attempts = if !options.retry {
            1
        } else {
            options
                .max_attempts
                .unwrap_or(policy.max_attempts)
                .clamp(1, policy.max_attempts)
        };
        let est_timeout_ms = self.estimate_peer_data_timeout(contact.as_ref(), payload.len());

        let new_entry = OutboundPeerData {
            packet_id: packet_id.clone(),
            app_id,
            peer_prefix: short_prefix.clone(),
            prefix_bytes,
            payload: payload.to_vec(),
            payload_hex,
            replace_key: options.replace_key.clone(),
            direct_only: options.direct_only,
            timestamp: unix_secs,
            attempt: 0,
            max_attempts,
            ack_tags: HashSet::new(),
            last_flood: is_flood_route,
            last_ack_tag: 0,
            last_est_timeout_ms: est_timeout_ms,
            last_defer_reason: None,
            defer_count: 0,
            retry_timer_id: None,
            awaiting_send_reply: false,
        };

        // Replace queued packet sharing the same replace_key (e.g. repeated sync requests).
        if let Some(ref rk) = options.replace_key {
            if let Some(queue) = self.peer_data_queues.get_mut(&short_prefix) {
                if let Some(idx) = queue
                    .iter()
                    .position(|item| item.app_id == app_id && item.replace_key.as_deref() == Some(rk.as_str()))
                {
                    let prev = std::mem::replace(&mut queue[idx], new_entry);
                    out.push(SessionEffect::PeerDataDelivery {
                        update: PeerDataDeliveryRecord {
                            packet_id: prev.packet_id,
                            app_id: prev.app_id,
                            peer_prefix: prev.peer_prefix,
                            status: "replaced".into(),
                            attempt: prev.attempt,
                            flood: None,
                            est_timeout_ms: None,
                            rtt_ms: None,
                            retry_after_ms: None,
                            reason: None,
                            error: None,
                        },
                    });
                    out.push(SessionEffect::PeerDataDelivery {
                        update: PeerDataDeliveryRecord {
                            packet_id: packet_id.clone(),
                            app_id,
                            peer_prefix: short_prefix.clone(),
                            status: "queued".into(),
                            attempt: 0,
                            flood: Some(is_flood_route),
                            est_timeout_ms: Some(est_timeout_ms),
                            rtt_ms: None,
                            retry_after_ms: None,
                            reason: None,
                            error: None,
                        },
                    });
                    if !self.peer_data_in_flight.contains_key(&short_prefix)
                        && !self.peer_data_pump_timers.contains_key(&short_prefix)
                    {
                        self.pump_peer_data_queue(&short_prefix, now_ms, &mut out);
                    }
                    return Ok((
                        PeerDataSendResult {
                            packet_id,
                            flood: is_flood_route,
                            ack_tag: 0,
                            est_timeout_ms,
                            queued: true,
                            coalesced: false,
                        },
                        out,
                    ));
                }
            }
        }

        let current_q_len = self
            .peer_data_queues
            .get(&short_prefix)
            .map(|q| q.len())
            .unwrap_or(0);
        if current_q_len >= policy.max_queue_per_peer {
            return Err(format!(
                "peerData queue full for peer ({} pending)",
                policy.max_queue_per_peer
            ));
        }

        let airtime_ms = self.estimate_peer_data_airtime(contact.as_ref(), payload.len());
        let delay = self.peer_data_guard.check_transmit_delay(
            &short_prefix,
            airtime_ms,
            is_flood_route,
            now_ms,
        );

        // Fast path: nothing in flight, nothing queued, and guard permits immediate TX.
        if !self.peer_data_in_flight.contains_key(&short_prefix)
            && current_q_len == 0
            && delay.delay_ms == 0
        {
            self.start_peer_data_in_flight(new_entry, now_ms, &mut out);
            return Ok((
                PeerDataSendResult {
                    packet_id,
                    flood: is_flood_route,
                    ack_tag: 0,
                    est_timeout_ms,
                    queued: false,
                    coalesced: false,
                },
                out,
            ));
        }

        // Serialized or deferred path: enqueue FIFO and wake when ready.
        let mut entry = new_entry;
        let is_deferred_head = !self.peer_data_in_flight.contains_key(&short_prefix)
            && current_q_len == 0
            && delay.delay_ms > 0;
        if is_deferred_head {
            entry.last_defer_reason = delay.reason;
        }
        self.peer_data_queues
            .entry(short_prefix.clone())
            .or_default()
            .push_back(entry);

        if is_deferred_head {
            out.push(SessionEffect::PeerDataDelivery {
                update: PeerDataDeliveryRecord {
                    packet_id: packet_id.clone(),
                    app_id,
                    peer_prefix: short_prefix.clone(),
                    status: "deferred".into(),
                    attempt: 0,
                    flood: Some(is_flood_route),
                    est_timeout_ms: Some(est_timeout_ms),
                    rtt_ms: None,
                    retry_after_ms: Some(delay.delay_ms.min(u32::MAX as u64) as u32),
                    reason: delay.reason.map(|r| r.as_str().to_string()),
                    error: None,
                },
            });
            self.schedule_peer_data_pump(&short_prefix, delay.delay_ms, &mut out);
        } else {
            out.push(SessionEffect::PeerDataDelivery {
                update: PeerDataDeliveryRecord {
                    packet_id: packet_id.clone(),
                    app_id,
                    peer_prefix: short_prefix.clone(),
                    status: "queued".into(),
                    attempt: 0,
                    flood: Some(is_flood_route),
                    est_timeout_ms: Some(est_timeout_ms),
                    rtt_ms: None,
                    retry_after_ms: None,
                    reason: None,
                    error: None,
                },
            });
            if !self.peer_data_in_flight.contains_key(&short_prefix)
                && !self.peer_data_pump_timers.contains_key(&short_prefix)
            {
                self.schedule_peer_data_pump(&short_prefix, delay.delay_ms.max(1), &mut out);
            }
        }

        Ok((
            PeerDataSendResult {
                packet_id,
                flood: is_flood_route,
                ack_tag: 0,
                est_timeout_ms,
                queued: true,
                coalesced: false,
            },
            out,
        ))
    }

    fn start_peer_data_in_flight(
        &mut self,
        mut entry: OutboundPeerData,
        now_ms: i64,
        out: &mut Vec<SessionEffect>,
    ) {
        entry.timestamp = (now_ms / 1000).max(0) as u32;
        entry.awaiting_send_reply = true;
        let peer_prefix = entry.peer_prefix.clone();
        let packet_id = entry.packet_id.clone();
        let app_id = entry.app_id;
        let attempt = entry.attempt;
        let body = match encode_send_peer_data_body(
            &entry.prefix_bytes,
            app_id,
            &entry.payload,
            attempt,
            entry.timestamp,
        ) {
            Ok(b) => b,
            Err(e) => {
                out.push(SessionEffect::PeerDataDelivery {
                    update: PeerDataDeliveryRecord {
                        packet_id,
                        app_id,
                        peer_prefix: peer_prefix.clone(),
                        status: "failed".into(),
                        attempt,
                        flood: None,
                        est_timeout_ms: None,
                        rtt_ms: None,
                        retry_after_ms: None,
                        reason: None,
                        error: Some(e.0),
                    },
                });
                self.pump_peer_data_queue(&peer_prefix, now_ms, out);
                return;
            }
        };
        let Some(client) = self.client.as_mut() else {
            out.push(SessionEffect::PeerDataDelivery {
                update: PeerDataDeliveryRecord {
                    packet_id,
                    app_id,
                    peer_prefix,
                    status: "failed".into(),
                    attempt,
                    flood: None,
                    est_timeout_ms: None,
                    rtt_ms: None,
                    retry_after_ms: None,
                    reason: None,
                    error: Some("not connected".into()),
                },
            });
            return;
        };
        self.peer_data_in_flight.insert(peer_prefix.clone(), entry);
        let (req_id, effs) = client.enqueue_mcrs(SUB_SEND_PEER_DATA, Some(&body));
        self.pending.insert(
            req_id,
            PendingOp::SendPeerData {
                packet_id,
                app_id,
                peer_prefix,
                attempt,
            },
        );
        self.translate_client_effects(effs, now_ms, out);
    }

    fn clear_peer_data_pump_timer(&mut self, peer_prefix: &str, out: &mut Vec<SessionEffect>) {
        if let Some(tid) = self.peer_data_pump_timers.remove(peer_prefix) {
            self.cancel_timer_id(tid, out);
        }
    }

    fn schedule_peer_data_pump(
        &mut self,
        peer_prefix: &str,
        delay_ms: u64,
        out: &mut Vec<SessionEffect>,
    ) {
        self.clear_peer_data_pump_timer(peer_prefix, out);
        let tid = self.alloc_timer(
            TimerTarget::PeerDataPump {
                peer_prefix: peer_prefix.to_string(),
            },
            delay_ms.max(1),
            out,
        );
        self.peer_data_pump_timers
            .insert(peer_prefix.to_string(), tid);
    }

    fn wake_peer_data_queue(&mut self, peer_prefix: &str, now_ms: i64, out: &mut Vec<SessionEffect>) {
        if self.peer_data_in_flight.contains_key(peer_prefix) {
            return;
        }
        let has_queued = self
            .peer_data_queues
            .get(peer_prefix)
            .map(|q| !q.is_empty())
            .unwrap_or(false);
        if !has_queued {
            return;
        }
        self.clear_peer_data_pump_timer(peer_prefix, out);
        self.pump_peer_data_queue(peer_prefix, now_ms, out);
    }

    fn pump_peer_data_queue(&mut self, peer_prefix: &str, now_ms: i64, out: &mut Vec<SessionEffect>) {
        if self.client.is_none() || self.peer_data_in_flight.contains_key(peer_prefix) {
            return;
        }
        loop {
            if self.client.is_none() || self.peer_data_in_flight.contains_key(peer_prefix) {
                break;
            }
            let Some(front_info) = self
                .peer_data_queues
                .get(peer_prefix)
                .and_then(|q| q.front())
                .map(|e| (e.direct_only, e.payload.len(), e.last_defer_reason))
            else {
                self.peer_data_queues.remove(peer_prefix);
                break;
            };

            let (direct_only, payload_len, last_defer_reason) = front_info;
            let contact = self.contact_by_prefix(peer_prefix).cloned();
            let is_flood_route = contact
                .as_ref()
                .map(|c| c.out_path_len == 0xFF)
                .unwrap_or(true);

            if is_flood_route && direct_only {
                let Some(next) = self
                    .peer_data_queues
                    .get_mut(peer_prefix)
                    .and_then(|q| q.pop_front())
                else {
                    break;
                };
                out.push(SessionEffect::PeerDataDelivery {
                    update: PeerDataDeliveryRecord {
                        packet_id: next.packet_id,
                        app_id: next.app_id,
                        peer_prefix: next.peer_prefix,
                        status: "failed".into(),
                        attempt: 0,
                        flood: Some(true),
                        est_timeout_ms: None,
                        rtt_ms: None,
                        retry_after_ms: None,
                        reason: None,
                        error: Some("direct route required; no path to peer".into()),
                    },
                });
                continue;
            }

            let max_flood = self.peer_data_guard.policy().max_flood_payload_bytes;
            if is_flood_route && payload_len > max_flood {
                let Some(next) = self
                    .peer_data_queues
                    .get_mut(peer_prefix)
                    .and_then(|q| q.pop_front())
                else {
                    break;
                };
                out.push(SessionEffect::PeerDataDelivery {
                    update: PeerDataDeliveryRecord {
                        packet_id: next.packet_id,
                        app_id: next.app_id,
                        peer_prefix: next.peer_prefix,
                        status: "failed".into(),
                        attempt: 0,
                        flood: Some(true),
                        est_timeout_ms: None,
                        rtt_ms: None,
                        retry_after_ms: None,
                        reason: None,
                        error: Some(format!(
                            "payload too large for flood ({payload_len} B > {max_flood} B); direct route required"
                        )),
                    },
                });
                continue;
            }

            let airtime_ms = self.estimate_peer_data_airtime(contact.as_ref(), payload_len);
            let delay = self.peer_data_guard.check_transmit_delay(
                peer_prefix,
                airtime_ms,
                is_flood_route,
                now_ms,
            );
            if delay.delay_ms > 0 {
                if delay.reason.is_some() && last_defer_reason != delay.reason {
                    if let Some(front) = self
                        .peer_data_queues
                        .get_mut(peer_prefix)
                        .and_then(|q| q.front_mut())
                    {
                        front.last_defer_reason = delay.reason;
                        out.push(SessionEffect::PeerDataDelivery {
                            update: PeerDataDeliveryRecord {
                                packet_id: front.packet_id.clone(),
                                app_id: front.app_id,
                                peer_prefix: front.peer_prefix.clone(),
                                status: "deferred".into(),
                                attempt: 0,
                                flood: Some(is_flood_route),
                                est_timeout_ms: Some(front.last_est_timeout_ms),
                                rtt_ms: None,
                                retry_after_ms: Some(delay.delay_ms.min(u32::MAX as u64) as u32),
                                reason: delay.reason.map(|r| r.as_str().to_string()),
                                error: None,
                            },
                        });
                    }
                }
                self.schedule_peer_data_pump(peer_prefix, delay.delay_ms, out);
                break;
            }

            let Some(next) = self
                .peer_data_queues
                .get_mut(peer_prefix)
                .and_then(|q| q.pop_front())
            else {
                break;
            };
            if self
                .peer_data_queues
                .get(peer_prefix)
                .map(|q| q.is_empty())
                .unwrap_or(false)
            {
                self.peer_data_queues.remove(peer_prefix);
            }
            self.start_peer_data_in_flight(next, now_ms, out);
            break;
        }
    }

    #[allow(clippy::too_many_arguments)]
    fn on_peer_data_sent_reply(
        &mut self,
        peer_prefix: &str,
        packet_id: &str,
        app_id: u16,
        attempt: u8,
        flood: bool,
        ack_tag: u32,
        est_timeout_ms: u32,
        now_ms: i64,
        out: &mut Vec<SessionEffect>,
    ) {
        let contact = if flood {
            None
        } else {
            self.contact_by_prefix(peer_prefix).cloned()
        };
        let payload_len = self
            .peer_data_in_flight
            .get(peer_prefix)
            .filter(|e| e.packet_id == packet_id)
            .map(|e| e.payload.len())
            .unwrap_or(24);
        let airtime_ms = self.estimate_peer_data_airtime(contact.as_ref(), payload_len);
        self.peer_data_guard
            .record_tx(peer_prefix, airtime_ms, flood, now_ms);

        let is_matching_in_flight = self
            .peer_data_in_flight
            .get(peer_prefix)
            .map(|e| e.packet_id == packet_id)
            .unwrap_or(false);
        if !is_matching_in_flight {
            return;
        }

        let (prev_timer, max_attempts) = {
            let entry = self.peer_data_in_flight.get_mut(peer_prefix).unwrap();
            entry.awaiting_send_reply = false;
            entry.ack_tags.insert(ack_tag);
            entry.last_flood = flood;
            entry.last_ack_tag = ack_tag;
            entry.last_est_timeout_ms = est_timeout_ms;
            (entry.retry_timer_id.take(), entry.max_attempts)
        };
        if let Some(tid) = prev_timer {
            self.cancel_timer_id(tid, out);
        }

        if attempt == 0 {
            out.push(SessionEffect::PeerDataDelivery {
                update: PeerDataDeliveryRecord {
                    packet_id: packet_id.to_string(),
                    app_id,
                    peer_prefix: peer_prefix.to_string(),
                    status: "sent".into(),
                    attempt: 0,
                    flood: Some(flood),
                    est_timeout_ms: Some(est_timeout_ms),
                    rtt_ms: None,
                    retry_after_ms: None,
                    reason: None,
                    error: None,
                },
            });
        }

        // After a flood attempt, never fire a second back-to-back flood: wait the full flood ACK
        // window, then only retry if a direct route arrived meanwhile; otherwise stop unconfirmed.
        let can_attempt_more = attempt.saturating_add(1) < max_attempts;
        let wait_ms = self.peer_data_guard.next_wait_ms(
            attempt,
            can_attempt_more && !flood,
            est_timeout_ms as u64,
            flood,
            now_ms,
        );
        let timer_id = self.alloc_timer(
            TimerTarget::PeerDataRetry {
                peer_prefix: peer_prefix.to_string(),
                packet_id: packet_id.to_string(),
            },
            wait_ms,
            out,
        );
        if let Some(entry) = self.peer_data_in_flight.get_mut(peer_prefix) {
            if entry.packet_id == packet_id {
                entry.retry_timer_id = Some(timer_id);
            }
        }
    }

    #[allow(clippy::too_many_arguments)]
    fn on_peer_data_send_failed(
        &mut self,
        peer_prefix: &str,
        packet_id: &str,
        app_id: u16,
        attempt: u8,
        error: String,
        now_ms: i64,
        out: &mut Vec<SessionEffect>,
    ) {
        let matched = self
            .peer_data_in_flight
            .get(peer_prefix)
            .map(|e| e.packet_id == packet_id)
            .unwrap_or(false);
        if matched {
            self.finish_peer_data_in_flight(peer_prefix, now_ms, out);
        }
        out.push(SessionEffect::PeerDataDelivery {
            update: PeerDataDeliveryRecord {
                packet_id: packet_id.to_string(),
                app_id,
                peer_prefix: peer_prefix.to_string(),
                status: "failed".into(),
                attempt,
                flood: None,
                est_timeout_ms: None,
                rtt_ms: None,
                retry_after_ms: None,
                reason: None,
                error: Some(error),
            },
        });
    }

    fn finish_peer_data_in_flight(
        &mut self,
        peer_prefix: &str,
        now_ms: i64,
        out: &mut Vec<SessionEffect>,
    ) {
        if let Some(entry) = self.peer_data_in_flight.remove(peer_prefix) {
            if let Some(tid) = entry.retry_timer_id {
                self.cancel_timer_id(tid, out);
            }
        }
        self.pump_peer_data_queue(peer_prefix, now_ms, out);
    }

    fn confirm_peer_data_ack(
        &mut self,
        ack_tag: u32,
        round_trip_ms: u32,
        now_ms: i64,
        out: &mut Vec<SessionEffect>,
    ) -> bool {
        let matched = self
            .peer_data_in_flight
            .iter()
            .find(|(_, entry)| entry.ack_tags.contains(&ack_tag))
            .map(|(prefix, entry)| {
                (
                    prefix.clone(),
                    entry.packet_id.clone(),
                    entry.app_id,
                    entry.attempt,
                    entry.last_flood,
                )
            });
        let Some((peer_prefix, packet_id, app_id, attempt, last_flood)) = matched else {
            return false;
        };
        if let Some(entry) = self.peer_data_in_flight.remove(&peer_prefix) {
            if let Some(tid) = entry.retry_timer_id {
                self.cancel_timer_id(tid, out);
            }
        }
        out.push(SessionEffect::PeerDataDelivery {
            update: PeerDataDeliveryRecord {
                packet_id,
                app_id,
                peer_prefix: peer_prefix.clone(),
                status: "delivered".into(),
                attempt,
                flood: Some(last_flood),
                est_timeout_ms: None,
                rtt_ms: Some(round_trip_ms),
                retry_after_ms: None,
                reason: None,
                error: None,
            },
        });
        self.pump_peer_data_queue(&peer_prefix, now_ms, out);
        true
    }

    fn on_peer_data_retry_timer(
        &mut self,
        peer_prefix: &str,
        packet_id: &str,
        timer_id: u64,
        now_ms: i64,
        out: &mut Vec<SessionEffect>,
    ) {
        let snapshot = {
            let Some(entry) = self.peer_data_in_flight.get_mut(peer_prefix) else {
                return;
            };
            if entry.packet_id != packet_id || entry.retry_timer_id != Some(timer_id) {
                return;
            }
            entry.retry_timer_id = None;
            (
                entry.app_id,
                entry.attempt,
                entry.max_attempts,
                entry.last_flood,
                entry.direct_only,
                entry.payload.len(),
                entry.defer_count,
                entry.prefix_bytes,
                entry.payload.clone(),
                entry.timestamp,
            )
        };
        if self.client.is_none() {
            return;
        }
        let (
            app_id,
            attempt,
            max_attempts,
            last_flood,
            direct_only,
            payload_len,
            defer_count,
            prefix_bytes,
            payload,
            timestamp,
        ) = snapshot;

        let contact = self.contact_by_prefix(peer_prefix).cloned();
        let currently_flood = contact
            .as_ref()
            .map(|c| c.out_path_len == 0xFF)
            .unwrap_or(true);
        let next_attempt = attempt.saturating_add(1);

        if next_attempt >= max_attempts || (last_flood && currently_flood) {
            self.finish_peer_data_in_flight(peer_prefix, now_ms, out);
            out.push(SessionEffect::PeerDataDelivery {
                update: PeerDataDeliveryRecord {
                    packet_id: packet_id.to_string(),
                    app_id,
                    peer_prefix: peer_prefix.to_string(),
                    status: "unconfirmed".into(),
                    attempt,
                    flood: Some(last_flood),
                    est_timeout_ms: None,
                    rtt_ms: None,
                    retry_after_ms: None,
                    reason: None,
                    error: None,
                },
            });
            return;
        }

        let policy = self.peer_data_guard.policy().clone();
        let manual_route = contact
            .as_ref()
            .map(|c| self.is_route_manual(&c.public_key))
            .unwrap_or(false);

        // Decide whether this retry should perform a rate-limited path discovery (reset_path + 1 flood).
        let want_path_discovery = !last_flood
            && !currently_flood
            && contact.is_some()
            && next_attempt == policy.direct_tries_before_backoff
            && !direct_only
            && !manual_route
            && payload_len <= policy.max_flood_payload_bytes
            && self
                .peer_data_guard
                .flood_cooldown_remaining_ms(peer_prefix, now_ms)
                == 0;

        let will_flood = currently_flood || want_path_discovery;

        // Never flood oversized payloads or violate directOnly even if the route was cleared mid-flight.
        if will_flood && (direct_only || payload_len > policy.max_flood_payload_bytes) {
            self.finish_peer_data_in_flight(peer_prefix, now_ms, out);
            out.push(SessionEffect::PeerDataDelivery {
                update: PeerDataDeliveryRecord {
                    packet_id: packet_id.to_string(),
                    app_id,
                    peer_prefix: peer_prefix.to_string(),
                    status: "unconfirmed".into(),
                    attempt,
                    flood: Some(last_flood),
                    est_timeout_ms: None,
                    rtt_ms: None,
                    retry_after_ms: None,
                    reason: None,
                    error: None,
                },
            });
            return;
        }

        // If the route disappeared externally while flood cooldown is active, stop rather than flooding.
        if currently_flood
            && self
                .peer_data_guard
                .flood_cooldown_remaining_ms(peer_prefix, now_ms)
                > 0
        {
            self.finish_peer_data_in_flight(peer_prefix, now_ms, out);
            out.push(SessionEffect::PeerDataDelivery {
                update: PeerDataDeliveryRecord {
                    packet_id: packet_id.to_string(),
                    app_id,
                    peer_prefix: peer_prefix.to_string(),
                    status: "unconfirmed".into(),
                    attempt,
                    flood: Some(last_flood),
                    est_timeout_ms: None,
                    rtt_ms: None,
                    retry_after_ms: None,
                    reason: None,
                    error: None,
                },
            });
            return;
        }

        let airtime_ms = self.estimate_peer_data_airtime(
            if will_flood { None } else { contact.as_ref() },
            payload_len,
        );
        let delay = self.peer_data_guard.check_transmit_delay(
            peer_prefix,
            airtime_ms,
            will_flood,
            now_ms,
        );
        if delay.delay_ms > 0 {
            let next_defer = defer_count.saturating_add(1);
            if next_defer > MAX_PEER_DATA_DEFERS {
                self.finish_peer_data_in_flight(peer_prefix, now_ms, out);
                out.push(SessionEffect::PeerDataDelivery {
                    update: PeerDataDeliveryRecord {
                        packet_id: packet_id.to_string(),
                        app_id,
                        peer_prefix: peer_prefix.to_string(),
                        status: "unconfirmed".into(),
                        attempt,
                        flood: Some(last_flood),
                        est_timeout_ms: None,
                        rtt_ms: None,
                        retry_after_ms: None,
                        reason: None,
                        error: None,
                    },
                });
                return;
            }
            if let Some(entry) = self.peer_data_in_flight.get_mut(peer_prefix) {
                entry.defer_count = next_defer;
            }
            out.push(SessionEffect::PeerDataDelivery {
                update: PeerDataDeliveryRecord {
                    packet_id: packet_id.to_string(),
                    app_id,
                    peer_prefix: peer_prefix.to_string(),
                    status: "deferred".into(),
                    attempt,
                    flood: Some(will_flood),
                    est_timeout_ms: None,
                    rtt_ms: None,
                    retry_after_ms: Some(delay.delay_ms.min(u32::MAX as u64) as u32),
                    reason: delay.reason.map(|r| r.as_str().to_string()),
                    error: None,
                },
            });
            let next_tid = self.alloc_timer(
                TimerTarget::PeerDataRetry {
                    peer_prefix: peer_prefix.to_string(),
                    packet_id: packet_id.to_string(),
                },
                delay.delay_ms,
                out,
            );
            if let Some(entry) = self.peer_data_in_flight.get_mut(peer_prefix) {
                entry.retry_timer_id = Some(next_tid);
            }
            return;
        }

        if let Some(entry) = self.peer_data_in_flight.get_mut(peer_prefix) {
            entry.attempt = next_attempt;
            entry.awaiting_send_reply = true;
        }
        out.push(SessionEffect::PeerDataDelivery {
            update: PeerDataDeliveryRecord {
                packet_id: packet_id.to_string(),
                app_id,
                peer_prefix: peer_prefix.to_string(),
                status: "retrying".into(),
                attempt: next_attempt,
                flood: Some(will_flood),
                est_timeout_ms: None,
                rtt_ms: None,
                retry_after_ms: None,
                reason: None,
                error: None,
            },
        });

        // If performing path discovery, enqueue reset_path right before SUB_SEND_PEER_DATA on the
        // serial client queue so the radio clears the stale route before transmitting the retry.
        if want_path_discovery {
            if let Some(ref c) = contact {
                if let Ok(key_bytes) = from_hex(&c.public_key) {
                    if let Ok(cmd) = commands::reset_path(&key_bytes) {
                        if let Some(client) = self.client.as_mut() {
                            let (rid, effs) = client.enqueue(RequestSpec::ok("resetPath", cmd));
                            self.pending
                                .insert(rid, PendingOp::ResetPath(c.public_key.clone()));
                            self.translate_client_effects(effs, now_ms, out);
                        }
                    }
                }
            }
        }

        let body = match encode_send_peer_data_body(
            &prefix_bytes,
            app_id,
            &payload,
            next_attempt,
            timestamp,
        ) {
            Ok(b) => b,
            Err(e) => {
                self.on_peer_data_send_failed(
                    peer_prefix,
                    packet_id,
                    app_id,
                    next_attempt,
                    e.0,
                    now_ms,
                    out,
                );
                return;
            }
        };
        let Some(client) = self.client.as_mut() else {
            return;
        };
        let (req_id, effs) = client.enqueue_mcrs(SUB_SEND_PEER_DATA, Some(&body));
        self.pending.insert(
            req_id,
            PendingOp::SendPeerData {
                packet_id: packet_id.to_string(),
                app_id,
                peer_prefix: peer_prefix.to_string(),
                attempt: next_attempt,
            },
        );
        self.translate_client_effects(effs, now_ms, out);
    }

    fn drop_peer_data_queues(&mut self, reason: &str, out: &mut Vec<SessionEffect>) {
        let pump_ids: Vec<u64> = self.peer_data_pump_timers.drain().map(|(_, id)| id).collect();
        for tid in pump_ids {
            self.cancel_timer_id(tid, out);
        }
        let in_flight: Vec<OutboundPeerData> =
            self.peer_data_in_flight.drain().map(|(_, e)| e).collect();
        for entry in in_flight {
            if let Some(tid) = entry.retry_timer_id {
                self.cancel_timer_id(tid, out);
            }
            out.push(SessionEffect::PeerDataDelivery {
                update: PeerDataDeliveryRecord {
                    packet_id: entry.packet_id,
                    app_id: entry.app_id,
                    peer_prefix: entry.peer_prefix,
                    status: "failed".into(),
                    attempt: entry.attempt,
                    flood: None,
                    est_timeout_ms: None,
                    rtt_ms: None,
                    retry_after_ms: None,
                    reason: None,
                    error: Some(reason.to_string()),
                },
            });
        }
        let queues: Vec<VecDeque<OutboundPeerData>> =
            self.peer_data_queues.drain().map(|(_, q)| q).collect();
        for mut queue in queues {
            while let Some(entry) = queue.pop_front() {
                out.push(SessionEffect::PeerDataDelivery {
                    update: PeerDataDeliveryRecord {
                        packet_id: entry.packet_id,
                        app_id: entry.app_id,
                        peer_prefix: entry.peer_prefix,
                        status: "failed".into(),
                        attempt: entry.attempt,
                        flood: None,
                        est_timeout_ms: None,
                        rtt_ms: None,
                        retry_after_ms: None,
                        reason: None,
                        error: Some(reason.to_string()),
                    },
                });
            }
        }
        self.peer_data_guard.reset_channel_state();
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
        let id = self.alloc_msg_id(now_ms);
        let record = MessageRecord {
            id: id.clone(),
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
            out.push(SessionEffect::UnreadChanged {
                conversation: conversation.clone(),
                count,
            });
        }
        self.adopt_pending_reactions(&conversation, &id, now_ms, out)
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
        if let (Some(by), Some(tr)) = (sender_name.as_deref(), parse_text_reaction(&text)) {
            return self.apply_reaction(
                &conversation,
                &tr.target,
                &tr.emoji,
                by,
                Some(&tr.to),
                timestamp,
                false,
                now_ms,
                out,
            );
        }
        let id = self.alloc_msg_id(now_ms);
        let record = MessageRecord {
            id: id.clone(),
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
            out.push(SessionEffect::UnreadChanged {
                conversation: conversation.clone(),
                count,
            });
        }
        self.adopt_pending_reactions(&conversation, &id, now_ms, out)
    }

    #[allow(clippy::too_many_arguments)]
    fn apply_reaction(
        &mut self,
        conversation: &str,
        target_hash: &[u8],
        emoji: &str,
        by: &str,
        to: Option<&str>,
        stamp: u32,
        replaces: bool,
        now_ms: i64,
        out: &mut Vec<SessionEffect>,
    ) -> bool {
        let me = self.self_info.as_ref().map(|s| s.name.clone());
        let is_mine = me.as_deref() == Some(by);
        let Some(list) = self.messages.get_mut(conversation) else {
            self.push_pending_reaction(PendingReaction {
                conversation: conversation.to_string(),
                target: target_hash.to_vec(),
                emoji: emoji.to_string(),
                by: by.to_string(),
                to: to.map(|s| s.to_string()),
                stamp,
                replaces,
                at_ms: now_ms,
            });
            return false;
        };
        let Some(msg) = list.iter_mut().rev().take(REACTION_REACH).find(|m| {
            if let Some(target_sender) = to {
                let sender = m.sender_name.as_deref().or_else(|| {
                    if m.direction == MessageDirection::Out {
                        me.as_deref()
                    } else {
                        None
                    }
                });
                if sender != Some(target_sender) {
                    return false;
                }
            }
            message_hash(&m.text, m.timestamp).as_slice() == target_hash
        }) else {
            self.push_pending_reaction(PendingReaction {
                conversation: conversation.to_string(),
                target: target_hash.to_vec(),
                emoji: emoji.to_string(),
                by: by.to_string(),
                to: to.map(|s| s.to_string()),
                stamp,
                replaces,
                at_ms: now_ms,
            });
            return false;
        };

        let effective_replaces = replaces || is_mine;
        if effective_replaces {
            msg.reactions
                .retain(|r| !(r.by == by || (is_mine && r.mine)));
        } else if msg.reactions.iter().any(|r| r.by == by && r.emoji == emoji) {
            return false;
        }
        let mut meta_changed = false;
        if !emoji.is_empty() {
            msg.reactions.push(ReactionRecord {
                emoji: emoji.to_string(),
                by: by.to_string(),
                stamp,
                mine: is_mine,
            });
            let is_my_msg = msg.direction == MessageDirection::Out;
            if is_my_msg && !is_mine && self.focused.as_deref() != Some(conversation) {
                self.unread_reactions
                    .insert(conversation.to_string(), msg.id.clone());
                meta_changed = true;
            }
        }
        out.push(SessionEffect::MessageUpdated {
            message: msg.clone(),
        });
        meta_changed
    }

    fn push_pending_reaction(&mut self, pending: PendingReaction) {
        let now_ms = pending.at_ms;
        self.pending_reactions
            .retain(|p| now_ms - p.at_ms < REACTION_WAIT_MS);
        self.pending_reactions.push(pending);
        if self.pending_reactions.len() > MAX_PENDING_REACTIONS {
            let excess = self.pending_reactions.len() - MAX_PENDING_REACTIONS;
            self.pending_reactions.drain(0..excess);
        }
    }

    fn adopt_pending_reactions(
        &mut self,
        conversation: &str,
        message_id: &str,
        now_ms: i64,
        out: &mut Vec<SessionEffect>,
    ) -> bool {
        if self.pending_reactions.is_empty() {
            return false;
        }
        self.pending_reactions
            .retain(|p| now_ms - p.at_ms < REACTION_WAIT_MS);
        let me = self.self_info.as_ref().map(|s| s.name.clone());
        let Some((msg_hash, msg_sender)) = self
            .messages
            .get(conversation)
            .and_then(|list| list.iter().rev().find(|m| m.id == message_id))
            .map(|m| {
                let sender = m.sender_name.clone().or_else(|| {
                    if m.direction == MessageDirection::Out {
                        me.clone()
                    } else {
                        None
                    }
                });
                (message_hash(&m.text, m.timestamp), sender)
            })
        else {
            return false;
        };

        let mut matched = Vec::new();
        let mut remaining = Vec::with_capacity(self.pending_reactions.len());
        for p in self.pending_reactions.drain(..) {
            let sender_ok = p
                .to
                .as_deref()
                .map(|target| msg_sender.as_deref() == Some(target))
                .unwrap_or(true);
            if p.conversation == conversation && sender_ok && p.target.as_slice() == msg_hash {
                matched.push(p);
            } else {
                remaining.push(p);
            }
        }
        self.pending_reactions = remaining;

        let mut meta_changed = false;
        for p in matched {
            if self.apply_reaction(
                &p.conversation,
                &p.target,
                &p.emoji,
                &p.by,
                p.to.as_deref(),
                p.stamp,
                p.replaces,
                now_ms,
                out,
            ) {
                meta_changed = true;
            }
        }
        meta_changed
    }

    fn upsert_contact(&mut self, rec: ContactRecord, out: &mut Vec<SessionEffect>) {
        self.upsert_contact_at(rec, 0, out);
    }

    fn upsert_contact_at(
        &mut self,
        mut rec: ContactRecord,
        now_ms: i64,
        out: &mut Vec<SessionEffect>,
    ) {
        let key = rec.public_key.to_ascii_lowercase();
        let name = rec.name.clone();
        if rec.path_since.is_none() {
            if rec.out_path_len == 0xFF {
                rec.path_since = None;
            } else if let Some(prev) = self.contacts.get(&key) {
                let same_route = route_signature(prev.out_path_len, &prev.out_path)
                    == route_signature(rec.out_path_len, &rec.out_path);
                rec.path_since = if same_route {
                    prev.path_since.or(if now_ms > 0 { Some(now_ms) } else { None })
                } else if now_ms > 0 {
                    Some(now_ms)
                } else {
                    prev.path_since
                };
            } else if now_ms > 0 {
                rec.path_since = Some(now_ms);
            }
        }
        let prev_was_flood = self
            .contacts
            .get(&key)
            .map(|c| c.out_path_len == 0xFF)
            .unwrap_or(true);
        let now_direct = rec.out_path_len != 0xFF;
        self.contacts.insert(key.clone(), rec);
        self.reconcile_prefix_conversation(&key, &name, out);
        if prev_was_flood && now_direct && now_ms > 0 && key.len() >= PUB_KEY_PREFIX_SIZE * 2 {
            let prefix = key[..PUB_KEY_PREFIX_SIZE * 2].to_string();
            self.wake_peer_data_queue(&prefix, now_ms, out);
        }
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

    // ---- Built-in Routing Engine API ----

    fn with_routing_engine<F>(&mut self, f: F) -> Vec<RoutingCmd>
    where
        F: FnOnce(&mut RoutingEngine, &RoutingCtx<'_>, &mut Vec<RoutingCmd>),
    {
        let mut cmds = Vec::new();
        let ctx = RoutingCtx {
            status: self.status,
            self_info: self.self_info.as_ref(),
            path_hash_mode: self.device_info.as_ref().and_then(|d| d.path_hash_mode),
            contacts: &self.contacts,
            routing: &self.routing,
            node_neighbours: &self.node_neighbours,
            node_neighbours_meta: &self.node_neighbours_meta,
            advert_paths: &self.advert_paths,
        };
        f(&mut self.routing_engine, &ctx, &mut cmds);
        cmds
    }

    fn routing_ctx(&self) -> RoutingCtx<'_> {
        RoutingCtx {
            status: self.status,
            self_info: self.self_info.as_ref(),
            path_hash_mode: self.device_info.as_ref().and_then(|d| d.path_hash_mode),
            contacts: &self.contacts,
            routing: &self.routing,
            node_neighbours: &self.node_neighbours,
            node_neighbours_meta: &self.node_neighbours_meta,
            advert_paths: &self.advert_paths,
        }
    }

    fn apply_routing_cmds(
        &mut self,
        cmds: Vec<RoutingCmd>,
        now_ms: i64,
        out: &mut Vec<SessionEffect>,
    ) {
        let mut emitted_routing_changed = false;
        for cmd in cmds {
            match cmd {
                RoutingCmd::SendTrace {
                    tag,
                    path_bytes,
                    flags,
                } => {
                    out.extend(self.send_trace_path_tagged(tag, &path_bytes, flags, now_ms));
                }
                RoutingCmd::SendPathDiscovery { key } => {
                    out.extend(self.send_path_discovery(&key, now_ms));
                }
                RoutingCmd::GetAdvertPath { key } => {
                    out.extend(self.get_advert_path(&key, now_ms));
                }
                RoutingCmd::SendNeighboursReq { key, count, offset } => {
                    out.extend(self.send_neighbours_req(&key, count, offset, now_ms));
                }
                RoutingCmd::SendDirectMessage { key, text } => {
                    let effs = self.send_direct(&key, &text, now_ms);
                    for e in &effs {
                        if let SessionEffect::MessageAdded { message } = e {
                            self.routing_engine
                                .bind_message_ping_id(&key, message.id.clone());
                            if matches!(
                                message.status,
                                MessageStatus::Delivered | MessageStatus::Failed
                            ) {
                                let mut follow = Vec::new();
                                self.routing_engine.on_message_status(
                                    &message.conversation,
                                    &message.id,
                                    message.status,
                                    now_ms,
                                    &mut follow,
                                );
                                self.apply_routing_cmds(follow, now_ms, out);
                            }
                        }
                    }
                    out.extend(effs);
                }
                RoutingCmd::SetContactRoute {
                    key,
                    out_path_len,
                    out_path_hex,
                    learned_at,
                } => {
                    out.extend(self.set_contact_route(
                        &key,
                        out_path_len,
                        &out_path_hex,
                        learned_at,
                        now_ms,
                    ));
                }
                RoutingCmd::ResetContactPath { key } => {
                    out.extend(self.reset_contact_path(&key, now_ms));
                }
                RoutingCmd::UseLearnedRoutes { key } => {
                    out.extend(self.use_learned_routes(&key, now_ms));
                }
                RoutingCmd::SetTimer { token, millis } => {
                    if let Some(prev_tid) = self.routing_timers.remove(&token) {
                        self.cancel_timer_id(prev_tid, out);
                    }
                    let tid = self.alloc_timer(
                        TimerTarget::Routing {
                            token: token.clone(),
                        },
                        millis,
                        out,
                    );
                    self.routing_timers.insert(token, tid);
                }
                RoutingCmd::CancelTimer { token } => {
                    if let Some(prev_tid) = self.routing_timers.remove(&token) {
                        self.cancel_timer_id(prev_tid, out);
                    }
                }
                RoutingCmd::EmitRoutingChanged => {
                    if !emitted_routing_changed {
                        emitted_routing_changed = true;
                        out.push(SessionEffect::RoutingChanged);
                    }
                }
                RoutingCmd::PersistLinkBook { radio_key } => {
                    out.push(SessionEffect::LinkBookPersist { radio_key });
                }
            }
        }
    }

    pub fn routing_snapshot(&self) -> &RoutingUiSnapshot {
        &self.routing_engine.state
    }

    pub fn routing_stats(&self) -> RoutingStats {
        self.routing_engine.stats()
    }

    pub fn routing_overlay(
        &self,
        selected_profile_key: Option<&str>,
        now_ms: i64,
        ru: bool,
    ) -> MapOverlay {
        let ctx = self.routing_ctx();
        self.routing_engine
            .compute_overlay(&ctx, selected_profile_key, now_ms, ru)
    }

    pub fn routing_relay_choices(
        &self,
        prev: &str,
        target: &str,
        taken: &[String],
        query: &str,
        size_bytes: usize,
        now_ms: i64,
    ) -> RelayChoices {
        let ctx = self.routing_ctx();
        self.routing_engine
            .compute_relay_choices(&ctx, prev, target, taken, query, size_bytes, now_ms)
    }

    pub fn routing_neighbour_rows(
        &self,
        hub_key: &str,
        now_ms: i64,
        order: NeighbourSort,
    ) -> Vec<NeighbourRow> {
        let ctx = self.routing_ctx();
        self.routing_engine
            .compute_neighbour_rows(&ctx, hub_key, now_ms, order)
    }

    pub fn routing_load_link_book(&mut self, radio_key: String, raw_json: &str, now_ms: i64) {
        self.routing_engine
            .load_link_book(radio_key, raw_json, now_ms);
    }

    pub fn routing_export_link_book(&mut self, now_ms: i64) -> Option<(String, String)> {
        self.routing_engine.export_link_book(now_ms)
    }

    pub fn routing_open_route(
        &mut self,
        key: &str,
        draft: Option<Vec<String>>,
        now_ms: i64,
    ) -> Vec<SessionEffect> {
        let mut out = Vec::new();
        let mut cmds = Vec::new();
        self.routing_engine.open_route(key, draft, &mut cmds);
        self.apply_routing_cmds(cmds, now_ms, &mut out);
        out
    }

    pub fn routing_edit_route(
        &mut self,
        key: &str,
        draft: Vec<String>,
        now_ms: i64,
    ) -> Vec<SessionEffect> {
        let mut out = Vec::new();
        let mut cmds = Vec::new();
        self.routing_engine.edit_route(key, draft, &mut cmds);
        self.apply_routing_cmds(cmds, now_ms, &mut out);
        out
    }

    pub fn routing_cancel_route_edit(&mut self, now_ms: i64) -> Vec<SessionEffect> {
        let mut out = Vec::new();
        let mut cmds = Vec::new();
        self.routing_engine.cancel_route_edit(&mut cmds);
        self.apply_routing_cmds(cmds, now_ms, &mut out);
        out
    }

    pub fn routing_open_span(
        &mut self,
        from: &str,
        to: Option<String>,
        now_ms: i64,
    ) -> Vec<SessionEffect> {
        let mut out = Vec::new();
        let mut cmds = Vec::new();
        self.routing_engine.open_span(from, to, &mut cmds);
        self.apply_routing_cmds(cmds, now_ms, &mut out);
        out
    }

    pub fn routing_open_neighbours(
        &mut self,
        key: &str,
        link: Option<String>,
        now_ms: i64,
    ) -> Vec<SessionEffect> {
        let mut out = Vec::new();
        let cmds = self.with_routing_engine(|eng, ctx, cmds| {
            eng.open_neighbours(ctx, key, link, now_ms, cmds);
        });
        self.apply_routing_cmds(cmds, now_ms, &mut out);
        out
    }

    pub fn routing_set_neighbour_link(
        &mut self,
        link: Option<String>,
        now_ms: i64,
    ) -> Vec<SessionEffect> {
        let mut out = Vec::new();
        let mut cmds = Vec::new();
        self.routing_engine.set_neighbour_link(link, &mut cmds);
        self.apply_routing_cmds(cmds, now_ms, &mut out);
        out
    }

    pub fn routing_set_neighbour_filter(
        &mut self,
        filter: NeighbourFilter,
        now_ms: i64,
    ) -> Vec<SessionEffect> {
        let mut out = Vec::new();
        let mut cmds = Vec::new();
        self.routing_engine.set_neighbour_filter(filter, &mut cmds);
        self.apply_routing_cmds(cmds, now_ms, &mut out);
        out
    }

    pub fn routing_set_neighbour_sort(
        &mut self,
        sort: NeighbourSort,
        now_ms: i64,
    ) -> Vec<SessionEffect> {
        let mut out = Vec::new();
        let mut cmds = Vec::new();
        self.routing_engine.set_neighbour_sort(sort, &mut cmds);
        self.apply_routing_cmds(cmds, now_ms, &mut out);
        out
    }

    pub fn routing_close_tool(&mut self, now_ms: i64) -> Vec<SessionEffect> {
        let mut out = Vec::new();
        let mut cmds = Vec::new();
        self.routing_engine.close_tool(&mut cmds);
        self.apply_routing_cmds(cmds, now_ms, &mut out);
        out
    }

    pub fn routing_close_all_tools(&mut self, now_ms: i64) -> Vec<SessionEffect> {
        let mut out = Vec::new();
        let mut cmds = Vec::new();
        self.routing_engine.close_all_tools(&mut cmds);
        self.apply_routing_cmds(cmds, now_ms, &mut out);
        out
    }

    pub fn routing_set_route(
        &mut self,
        key: &str,
        hashes: &[String],
        learned_at: Option<i64>,
        now_ms: i64,
    ) -> (bool, Vec<SessionEffect>) {
        let mut out = Vec::new();
        let mut ok = false;
        let cmds = self.with_routing_engine(|eng, ctx, cmds| {
            ok = eng.set_route(ctx, key, hashes, learned_at, cmds);
        });
        self.apply_routing_cmds(cmds, now_ms, &mut out);
        (ok, out)
    }

    pub fn routing_forget_route(&mut self, key: &str, now_ms: i64) -> Vec<SessionEffect> {
        let mut out = Vec::new();
        let mut cmds = Vec::new();
        self.routing_engine.forget_route(key, &mut cmds);
        self.apply_routing_cmds(cmds, now_ms, &mut out);
        out
    }

    pub fn routing_set_way(
        &mut self,
        key: &str,
        way: PingWay,
        now_ms: i64,
    ) -> Vec<SessionEffect> {
        let mut out = Vec::new();
        let mut cmds = Vec::new();
        self.routing_engine.set_way(key, way, &mut cmds);
        self.apply_routing_cmds(cmds, now_ms, &mut out);
        out
    }

    pub fn routing_forget_way(&mut self, key: &str, now_ms: i64) -> Vec<SessionEffect> {
        let mut out = Vec::new();
        let mut cmds = Vec::new();
        self.routing_engine.forget_way(key, &mut cmds);
        self.apply_routing_cmds(cmds, now_ms, &mut out);
        out
    }

    pub fn routing_stop_ping(&mut self, key: &str, now_ms: i64) -> Vec<SessionEffect> {
        let mut out = Vec::new();
        let mut cmds = Vec::new();
        self.routing_engine.stop_ping(key, &mut cmds);
        self.apply_routing_cmds(cmds, now_ms, &mut out);
        out
    }

    pub fn routing_clear_ping(&mut self, key: &str, now_ms: i64) -> Vec<SessionEffect> {
        let mut out = Vec::new();
        let mut cmds = Vec::new();
        self.routing_engine.clear_ping(key, &mut cmds);
        self.apply_routing_cmds(cmds, now_ms, &mut out);
        out
    }

    pub fn routing_settle_ping(
        &mut self,
        key: &str,
        relays: &[String],
        now_ms: i64,
    ) -> Vec<SessionEffect> {
        let mut out = Vec::new();
        let mut cmds = Vec::new();
        self.routing_engine.settle_ping(key, relays, &mut cmds);
        self.apply_routing_cmds(cmds, now_ms, &mut out);
        out
    }

    pub fn routing_settle_direct(&mut self, key: &str, now_ms: i64) -> Vec<SessionEffect> {
        let mut out = Vec::new();
        let mut cmds = Vec::new();
        self.routing_engine.settle_direct(key, &mut cmds);
        self.apply_routing_cmds(cmds, now_ms, &mut out);
        out
    }

    pub fn routing_ping_once(
        &mut self,
        key: &str,
        direct: bool,
        now_ms: i64,
    ) -> Vec<SessionEffect> {
        let mut out = Vec::new();
        let cmds = self.with_routing_engine(|eng, ctx, cmds| {
            eng.ping_once(ctx, key, direct, now_ms, cmds);
        });
        self.apply_routing_cmds(cmds, now_ms, &mut out);
        out
    }

    pub fn routing_ping(
        &mut self,
        key: &str,
        via: Option<Vec<String>>,
        now_ms: i64,
    ) -> Vec<SessionEffect> {
        let mut out = Vec::new();
        let cmds = self.with_routing_engine(|eng, ctx, cmds| {
            eng.ping(ctx, key, via, now_ms, cmds);
        });
        self.apply_routing_cmds(cmds, now_ms, &mut out);
        out
    }

    pub fn routing_find_way_round(&mut self, key: &str, now_ms: i64) -> Vec<SessionEffect> {
        let mut out = Vec::new();
        let cmds = self.with_routing_engine(|eng, ctx, cmds| {
            eng.find_way_round(ctx, key, now_ms, cmds);
        });
        self.apply_routing_cmds(cmds, now_ms, &mut out);
        out
    }

    pub fn routing_keep_looking(&mut self, key: &str, now_ms: i64) -> Vec<SessionEffect> {
        let mut out = Vec::new();
        let cmds = self.with_routing_engine(|eng, ctx, cmds| {
            eng.keep_looking(ctx, key, now_ms, cmds);
        });
        self.apply_routing_cmds(cmds, now_ms, &mut out);
        out
    }

    pub fn routing_undo_found(&mut self, key: &str, now_ms: i64) -> Vec<SessionEffect> {
        let mut out = Vec::new();
        let cmds = self.with_routing_engine(|eng, ctx, cmds| {
            eng.undo_found(ctx, key, cmds);
        });
        self.apply_routing_cmds(cmds, now_ms, &mut out);
        out
    }

    pub fn routing_discover(&mut self, key: &str, now_ms: i64) -> Vec<SessionEffect> {
        let mut out = Vec::new();
        let cmds = self.with_routing_engine(|eng, ctx, cmds| {
            eng.discover(ctx, key, now_ms, cmds);
        });
        self.apply_routing_cmds(cmds, now_ms, &mut out);
        out
    }

    pub fn routing_undo_discovery(&mut self, key: &str, now_ms: i64) -> Vec<SessionEffect> {
        let mut out = Vec::new();
        let cmds = self.with_routing_engine(|eng, ctx, cmds| {
            eng.undo_discovery(ctx, key, cmds);
        });
        self.apply_routing_cmds(cmds, now_ms, &mut out);
        out
    }

    pub fn routing_forget_discovery(&mut self, key: &str, now_ms: i64) -> Vec<SessionEffect> {
        let mut out = Vec::new();
        let mut cmds = Vec::new();
        self.routing_engine.forget_discovery(key, &mut cmds);
        self.apply_routing_cmds(cmds, now_ms, &mut out);
        out
    }

    pub fn routing_ping_by_message(&mut self, key: &str, now_ms: i64) -> Vec<SessionEffect> {
        let mut out = Vec::new();
        let mut cmds = Vec::new();
        self.routing_engine
            .ping_by_message(key, now_ms, &mut cmds);
        self.apply_routing_cmds(cmds, now_ms, &mut out);
        out
    }

    pub fn routing_fetch_all_neighbours(
        &mut self,
        key: &str,
        force: bool,
        now_ms: i64,
    ) -> Vec<SessionEffect> {
        let mut out = Vec::new();
        let cmds = self.with_routing_engine(|eng, ctx, cmds| {
            eng.fetch_all_neighbours(ctx, key, force, now_ms, cmds);
        });
        self.apply_routing_cmds(cmds, now_ms, &mut out);
        out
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
