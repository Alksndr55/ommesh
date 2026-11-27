//! Decoding every frame the companion firmware writes (responses and pushes).

use std::collections::BTreeMap;

use serde::{Deserialize, Serialize};

use crate::bytes::{from_utf8_nul, path_byte_length, path_hash_count, ByteReader, ProtocolError};
use crate::codes::*;
use crate::lpp::{decode_lpp, LppReading};
use crate::peer::PeerSide;

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Contact {
    pub public_key: Vec<u8>,
    #[serde(rename = "type")]
    pub kind: u8,
    pub flags: u8,
    pub out_path_len: u8,
    pub out_path: Vec<u8>,
    pub name: String,
    pub last_advert: u32,
    pub lat: f64,
    pub lon: f64,
    pub last_mod: u32,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SelfInfo {
    pub adv_type: u8,
    pub tx_power: i8,
    pub max_tx_power: i8,
    pub public_key: Vec<u8>,
    pub lat: f64,
    pub lon: f64,
    pub multi_acks: u8,
    pub advert_loc_policy: u8,
    pub telemetry_mode_base: u8,
    pub telemetry_mode_location: u8,
    pub telemetry_mode_environment: u8,
    pub manual_add_contacts: u8,
    pub frequency_khz: u32,
    pub bandwidth_hz: u32,
    pub spreading_factor: u8,
    pub coding_rate: u8,
    pub name: String,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DeviceInfo {
    pub firmware_ver_code: u8,
    pub max_contacts: u16,
    pub max_channels: u8,
    pub ble_pin: u32,
    pub build_date: String,
    pub manufacturer: String,
    pub firmware_version: String,
    pub repeat_enabled: Option<bool>,
    pub path_hash_mode: Option<u8>,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct NodeStats {
    pub battery_mv: u16,
    pub tx_queue_len: u16,
    pub noise_floor: i16,
    pub last_rssi: i16,
    pub packets_recv: u32,
    pub packets_sent: u32,
    pub air_time_secs: u32,
    pub up_time_secs: u32,
    pub sent_flood: u32,
    pub sent_direct: u32,
    pub recv_flood: u32,
    pub recv_direct: u32,
    pub err_events: u16,
    pub last_snr: f64,
    pub direct_dups: u16,
    pub flood_dups: u16,
    pub rx_air_time_secs: Option<u32>,
    pub recv_errors: Option<u32>,
    pub posted: Option<u16>,
    pub post_pushes: Option<u16>,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Neighbour {
    pub prefix: Vec<u8>,
    pub heard_secs_ago: u32,
    pub snr: f64,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct NeighboursPage {
    pub total: u16,
    pub neighbours: Vec<Neighbour>,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct AccessEntry {
    pub prefix: Vec<u8>,
    pub permissions: u8,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct OwnerInfo {
    pub firmware: String,
    pub name: String,
    pub owner: String,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SeriesSummary {
    pub channel: u8,
    pub lpp_type: u8,
    pub min: f64,
    pub max: f64,
    pub avg: f64,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct AvgMinMax {
    pub time: u32,
    pub series: Vec<SeriesSummary>,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct FreqRange {
    pub lower_khz: u32,
    pub upper_khz: u32,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(tag = "kind", rename_all = "camelCase")]
pub enum Frame {
    // Responses.
    Ok,
    Err { code: u8 },
    ContactsStart { count: u32 },
    Contact { contact: Contact },
    #[serde(rename_all = "camelCase")]
    EndOfContacts { most_recent_last_mod: u32 },
    SelfInfo { info: SelfInfo },
    #[serde(rename_all = "camelCase")]
    Sent { flood: bool, ack_tag: u32, est_timeout_ms: u32 },
    #[serde(rename_all = "camelCase")]
    ContactMessage {
        snr: Option<f64>,
        sender_prefix: Vec<u8>,
        path_len: Option<usize>,
        txt_type: u8,
        timestamp: u32,
        signer_prefix: Option<Vec<u8>>,
        text: String,
    },
    #[serde(rename_all = "camelCase")]
    ChannelMessage {
        snr: Option<f64>,
        channel_index: u8,
        path_len: Option<usize>,
        txt_type: u8,
        timestamp: u32,
        text: String,
    },
    #[serde(rename_all = "camelCase")]
    ChannelData {
        snr: f64,
        channel_index: u8,
        path_len: Option<usize>,
        data_type: u16,
        data: Vec<u8>,
    },
    CurrTime { time: u32 },
    NoMoreMessages,
    ExportContact { advert: Vec<u8> },
    #[serde(rename_all = "camelCase")]
    BattAndStorage { battery_mv: u16, storage_used_kb: u32, storage_total_kb: u32 },
    DeviceInfo { info: DeviceInfo },
    PrivateKey { key: Vec<u8> },
    Disabled,
    #[serde(rename_all = "camelCase")]
    ChannelInfo { index: u8, name: String, secret: Vec<u8> },
    #[serde(rename_all = "camelCase")]
    SignStart { max_length: u32 },
    Signature { signature: Vec<u8> },
    CustomVars { vars: BTreeMap<String, String> },
    #[serde(rename_all = "camelCase")]
    AdvertPath { received_at: u32, path_len: u8, path: Vec<u8> },
    #[serde(rename_all = "camelCase")]
    TuningParams { rx_delay_base: f64, airtime_factor: f64 },
    #[serde(rename_all = "camelCase")]
    StatsCore { battery_mv: u16, uptime_secs: u32, err_flags: u16, queue_len: u8 },
    #[serde(rename_all = "camelCase")]
    StatsRadio { noise_floor: i16, last_rssi: i8, last_snr: f64, tx_air_secs: u32, rx_air_secs: u32 },
    #[serde(rename_all = "camelCase")]
    StatsPackets {
        recv: u32,
        sent: u32,
        sent_flood: u32,
        sent_direct: u32,
        recv_flood: u32,
        recv_direct: u32,
        recv_errors: u32,
    },
    #[serde(rename_all = "camelCase")]
    AutoAddConfig { config: u8, max_hops: u8 },
    AllowedRepeatFreq { ranges: Vec<FreqRange> },
    DefaultFloodScope { name: Option<String>, key: Option<Vec<u8>> },
    CliReply { text: String },
    Mcrs { sub: u8, payload: Vec<u8> },

    // Pushes.
    #[serde(rename_all = "camelCase")]
    Advert { public_key: Vec<u8> },
    #[serde(rename_all = "camelCase")]
    PathUpdated { public_key: Vec<u8> },
    #[serde(rename_all = "camelCase")]
    SendConfirmed { ack_tag: u32, round_trip_ms: u32 },
    MsgWaiting,
    RawData { snr: f64, rssi: i8, payload: Vec<u8> },
    #[serde(rename_all = "camelCase")]
    LoginSuccess {
        admin_flag: u8,
        prefix: Vec<u8>,
        server_time: Option<u32>,
        permissions: Option<u8>,
        firmware_level: Option<u8>,
    },
    LoginFail { prefix: Vec<u8> },
    StatusResponse { prefix: Vec<u8>, raw: Vec<u8> },
    LogRxData { snr: f64, rssi: i8, raw: Vec<u8> },
    TraceData { flags: u8, tag: u32, auth: u32, hashes: Vec<u8>, snrs: Vec<f64> },
    NewAdvert { contact: Contact },
    TelemetryResponse { prefix: Vec<u8>, readings: Vec<LppReading>, raw: Vec<u8> },
    BinaryResponse { tag: u32, data: Vec<u8> },
    #[serde(rename_all = "camelCase")]
    PathDiscoveryResponse {
        prefix: Vec<u8>,
        out_path_len: u8,
        out_path: Vec<u8>,
        in_path_len: u8,
        in_path: Vec<u8>,
    },
    #[serde(rename_all = "camelCase")]
    ControlData { snr: f64, rssi: i8, path_len: u8, payload: Vec<u8> },
    #[serde(rename_all = "camelCase")]
    ContactDeleted { public_key: Vec<u8> },
    ContactsFull,
    McrsPush { sub: u8, payload: Vec<u8> },
    Mirror { command: Vec<u8>, answer: Vec<u8> },
    PeerHello { version: u8, side: PeerSide },
    PeerEntry { key: String, value: Vec<u8> },

    // Unknown / unparseable.
    Unknown { code: i32, raw: Vec<u8> },
}

impl Frame {
    pub fn is_push(&self) -> bool {
        matches!(
            self,
            Frame::Advert { .. }
                | Frame::PathUpdated { .. }
                | Frame::SendConfirmed { .. }
                | Frame::MsgWaiting
                | Frame::RawData { .. }
                | Frame::LoginSuccess { .. }
                | Frame::LoginFail { .. }
                | Frame::StatusResponse { .. }
                | Frame::LogRxData { .. }
                | Frame::TraceData { .. }
                | Frame::NewAdvert { .. }
                | Frame::TelemetryResponse { .. }
                | Frame::BinaryResponse { .. }
                | Frame::PathDiscoveryResponse { .. }
                | Frame::ControlData { .. }
                | Frame::ContactDeleted { .. }
                | Frame::ContactsFull
                | Frame::McrsPush { .. }
                | Frame::Mirror { .. }
                | Frame::PeerHello { .. }
                | Frame::PeerEntry { .. }
        )
    }
}

fn hops(path_len: u8) -> Option<usize> {
    if path_len == OUT_PATH_UNKNOWN {
        None
    } else {
        Some(path_hash_count(path_len))
    }
}

fn snr(raw: i8) -> f64 {
    raw as f64 / 4.0
}

fn read_contact(r: &mut ByteReader<'_>) -> Result<Contact, ProtocolError> {
    Ok(Contact {
        public_key: r.take(PUB_KEY_SIZE)?,
        kind: r.u8()?,
        flags: r.u8()?,
        out_path_len: r.u8()?,
        out_path: r.take(MAX_PATH_SIZE)?,
        name: r.fixed_string(32)?,
        last_advert: r.u32()?,
        lat: r.i32()? as f64 / 1e6,
        lon: r.i32()? as f64 / 1e6,
        last_mod: r.u32()?,
    })
}

fn read_self_info(r: &mut ByteReader<'_>) -> Result<SelfInfo, ProtocolError> {
    let adv_type = r.u8()?;
    let tx_power = r.i8()?;
    let max_tx_power = r.i8()?;
    let public_key = r.take(PUB_KEY_SIZE)?;
    let lat = r.i32()? as f64 / 1e6;
    let lon = r.i32()? as f64 / 1e6;
    let multi_acks = r.u8()?;
    let advert_loc_policy = r.u8()?;
    let modes = r.u8()?;
    let manual_add_contacts = r.u8()?;
    let frequency_khz = r.u32()?;
    let bandwidth_hz = r.u32()?;
    let spreading_factor = r.u8()?;
    let coding_rate = r.u8()?;
    let name = r.rest_string();
    Ok(SelfInfo {
        adv_type,
        tx_power,
        max_tx_power,
        public_key,
        lat,
        lon,
        multi_acks,
        advert_loc_policy,
        telemetry_mode_base: modes & 0x03,
        telemetry_mode_location: (modes >> 2) & 0x03,
        telemetry_mode_environment: (modes >> 4) & 0x03,
        manual_add_contacts,
        frequency_khz,
        bandwidth_hz,
        spreading_factor,
        coding_rate,
        name,
    })
}

fn read_device_info(r: &mut ByteReader<'_>) -> Result<DeviceInfo, ProtocolError> {
    let firmware_ver_code = r.u8()?;
    let max_contacts = (r.u8()? as u16) * 2;
    let max_channels = r.u8()?;
    let ble_pin = r.u32()?;
    let build_date = r.fixed_string(12)?;
    let manufacturer = r.fixed_string(40)?;
    let firmware_version = r.fixed_string(20)?;
    let repeat_enabled = if r.remaining() >= 1 {
        Some(r.u8()? != 0)
    } else {
        None
    };
    let path_hash_mode = if r.remaining() >= 1 {
        Some(r.u8()?)
    } else {
        None
    };
    Ok(DeviceInfo {
        firmware_ver_code,
        max_contacts,
        max_channels,
        ble_pin,
        build_date,
        manufacturer,
        firmware_version,
        repeat_enabled,
        path_hash_mode,
    })
}

pub fn read_node_stats(bytes: &[u8], is_room: bool) -> Option<NodeStats> {
    if bytes.len() < 48 {
        return None;
    }
    let mut r = ByteReader::new(bytes);
    let mut stats = NodeStats {
        battery_mv: r.u16().ok()?,
        tx_queue_len: r.u16().ok()?,
        noise_floor: r.i16().ok()?,
        last_rssi: r.i16().ok()?,
        packets_recv: r.u32().ok()?,
        packets_sent: r.u32().ok()?,
        air_time_secs: r.u32().ok()?,
        up_time_secs: r.u32().ok()?,
        sent_flood: r.u32().ok()?,
        sent_direct: r.u32().ok()?,
        recv_flood: r.u32().ok()?,
        recv_direct: r.u32().ok()?,
        err_events: r.u16().ok()?,
        last_snr: r.i16().ok()? as f64 / 4.0,
        direct_dups: r.u16().ok()?,
        flood_dups: r.u16().ok()?,
        rx_air_time_secs: None,
        recv_errors: None,
        posted: None,
        post_pushes: None,
    };
    if is_room {
        if r.remaining() >= 4 {
            stats.posted = r.u16().ok();
            stats.post_pushes = r.u16().ok();
        }
    } else {
        if r.remaining() >= 4 {
            stats.rx_air_time_secs = r.u32().ok();
        }
        if r.remaining() >= 4 {
            stats.recv_errors = r.u32().ok();
        }
    }
    Some(stats)
}

pub fn read_neighbours(bytes: &[u8], prefix_length: usize) -> Result<NeighboursPage, ProtocolError> {
    let mut r = ByteReader::new(bytes);
    let total = r.u16()?;
    let count = r.u16()? as usize;
    let mut neighbours = Vec::new();
    for _ in 0..count {
        if r.remaining() < prefix_length + 5 {
            break;
        }
        neighbours.push(Neighbour {
            prefix: r.take(prefix_length)?,
            heard_secs_ago: r.u32()?,
            snr: snr(r.i8()?),
        });
    }
    Ok(NeighboursPage { total, neighbours })
}

pub fn read_access_list(bytes: &[u8]) -> Vec<AccessEntry> {
    let mut r = ByteReader::new(bytes);
    let mut entries = Vec::new();
    while r.remaining() >= PUB_KEY_PREFIX_SIZE + 1 {
        let Ok(prefix) = r.take(PUB_KEY_PREFIX_SIZE) else { break };
        let Ok(permissions) = r.u8() else { break };
        if permissions == 0 {
            break;
        }
        entries.push(AccessEntry { prefix, permissions });
    }
    entries
}

pub fn read_owner_info(bytes: &[u8]) -> OwnerInfo {
    let text = from_utf8_nul(bytes);
    let Some(first) = text.find('\n') else {
        return OwnerInfo {
            firmware: text,
            name: String::new(),
            owner: String::new(),
        };
    };
    let rest = &text[first + 1..];
    match rest.find('\n') {
        None => OwnerInfo {
            firmware: text[..first].to_string(),
            name: rest.to_string(),
            owner: String::new(),
        },
        Some(second) => OwnerInfo {
            firmware: text[..first].to_string(),
            name: rest[..second].to_string(),
            owner: rest[second + 1..].to_string(),
        },
    }
}

pub fn read_avg_min_max(bytes: &[u8]) -> Result<AvgMinMax, ProtocolError> {
    let mut r = ByteReader::new(bytes);
    let time = r.u32()?;
    let mut series = Vec::new();
    while r.remaining() >= 2 {
        let channel = r.u8()?;
        let lpp_type = r.u8()?;
        if channel == 0 && lpp_type == 0 {
            break;
        }
        let size = series_size(lpp_type);
        if r.remaining() < size * 3 {
            break;
        }
        let scale = series_scale(lpp_type);
        let signed = is_signed_series(lpp_type);
        let min = series_value(r.take_slice(size)?, scale, signed);
        let max = series_value(r.take_slice(size)?, scale, signed);
        let avg = series_value(r.take_slice(size)?, scale, signed);
        series.push(SeriesSummary {
            channel,
            lpp_type,
            min,
            max,
            avg,
        });
    }
    Ok(AvgMinMax { time, series })
}

fn is_signed_series(kind: u8) -> bool {
    matches!(kind, 0x79 | 0x67 | 0x86 | 0x02 | 0x03 | 0x88 | 0x71)
}

fn series_size(kind: u8) -> usize {
    match kind {
        0x88 => 9,
        0x86 | 0x71 => 6,
        0x64 | 0x76 | 0x82 | 0x83 | 0x85 => 4,
        0x87 => 3,
        0x02 | 0x03 | 0x65 | 0x67 | 0x7d | 0x73 | 0x68 | 0x79 | 0x74 | 0x75 | 0x84 | 0x80 => 2,
        _ => 1,
    }
}

fn series_scale(kind: u8) -> f64 {
    match kind {
        0x75 | 0x82 | 0x83 => 1000.0,
        0x74 | 0x02 | 0x03 => 100.0,
        0x67 | 0x73 | 0x68 => 10.0,
        _ => 1.0,
    }
}

fn series_value(bytes: &[u8], scale: f64, signed: bool) -> f64 {
    if bytes.len() > 4 {
        return f64::NAN;
    }
    let mut v: f64 = 0.0;
    for &b in bytes {
        v = v * 256.0 + b as f64;
    }
    let top = 2.0_f64.powi((bytes.len() as i32) * 8 - 1);
    if signed && v >= top {
        v -= top * 2.0;
    }
    v / scale
}

fn read_contact_message(r: &mut ByteReader<'_>, v3: bool) -> Result<Frame, ProtocolError> {
    let snr_val = if v3 {
        let s = snr(r.i8()?);
        r.skip(2)?;
        Some(s)
    } else {
        None
    };
    let sender_prefix = r.take(PUB_KEY_PREFIX_SIZE)?;
    let path_len = hops(r.u8()?);
    let txt_type = r.u8()?;
    let timestamp = r.u32()?;
    let signer_prefix = if txt_type == TXT_TYPE_SIGNED_PLAIN {
        Some(r.take(4)?)
    } else {
        None
    };
    let text = r.rest_string();
    Ok(Frame::ContactMessage {
        snr: snr_val,
        sender_prefix,
        path_len,
        txt_type,
        timestamp,
        signer_prefix,
        text,
    })
}

fn read_channel_message(r: &mut ByteReader<'_>, v3: bool) -> Result<Frame, ProtocolError> {
    let snr_val = if v3 {
        let s = snr(r.i8()?);
        r.skip(2)?;
        Some(s)
    } else {
        None
    };
    let channel_index = r.u8()?;
    let path_len = hops(r.u8()?);
    let txt_type = r.u8()?;
    let timestamp = r.u32()?;
    let text = r.rest_string();
    Ok(Frame::ChannelMessage {
        snr: snr_val,
        channel_index,
        path_len,
        txt_type,
        timestamp,
        text,
    })
}

fn decode_response(code: u8, r: &mut ByteReader<'_>) -> Result<Option<Frame>, ProtocolError> {
    Ok(Some(match code {
        RESP_OK => Frame::Ok,
        RESP_ERR => Frame::Err {
            code: if r.remaining() > 0 { r.u8()? } else { 0 },
        },
        RESP_CONTACTS_START => Frame::ContactsStart { count: r.u32()? },
        RESP_CONTACT => Frame::Contact {
            contact: read_contact(r)?,
        },
        RESP_END_OF_CONTACTS => Frame::EndOfContacts {
            most_recent_last_mod: if r.remaining() >= 4 { r.u32()? } else { 0 },
        },
        RESP_SELF_INFO => Frame::SelfInfo {
            info: read_self_info(r)?,
        },
        RESP_SENT => Frame::Sent {
            flood: r.u8()? == 1,
            ack_tag: r.u32()?,
            est_timeout_ms: r.u32()?,
        },
        RESP_CONTACT_MSG_RECV => read_contact_message(r, false)?,
        RESP_CONTACT_MSG_RECV_V3 => read_contact_message(r, true)?,
        RESP_CHANNEL_MSG_RECV => read_channel_message(r, false)?,
        RESP_CHANNEL_MSG_RECV_V3 => read_channel_message(r, true)?,
        RESP_CHANNEL_DATA_RECV => {
            let snr_val = snr(r.i8()?);
            r.skip(2)?;
            let channel_index = r.u8()?;
            let path_len = hops(r.u8()?);
            let data_type = r.u16()?;
            let length = r.u8()? as usize;
            let take = length.min(r.remaining());
            Frame::ChannelData {
                snr: snr_val,
                channel_index,
                path_len,
                data_type,
                data: r.take(take)?,
            }
        }
        RESP_CURR_TIME => Frame::CurrTime { time: r.u32()? },
        RESP_NO_MORE_MESSAGES => Frame::NoMoreMessages,
        RESP_EXPORT_CONTACT => Frame::ExportContact { advert: r.rest() },
        RESP_BATT_AND_STORAGE => Frame::BattAndStorage {
            battery_mv: r.u16()?,
            storage_used_kb: r.u32()?,
            storage_total_kb: r.u32()?,
        },
        RESP_DEVICE_INFO => Frame::DeviceInfo {
            info: read_device_info(r)?,
        },
        RESP_PRIVATE_KEY => Frame::PrivateKey { key: r.rest() },
        RESP_DISABLED => Frame::Disabled,
        RESP_CHANNEL_INFO => Frame::ChannelInfo {
            index: r.u8()?,
            name: r.fixed_string(32)?,
            secret: r.take(16)?,
        },
        RESP_SIGN_START => {
            r.skip(1)?;
            Frame::SignStart {
                max_length: r.u32()?,
            }
        }
        RESP_SIGNATURE => Frame::Signature {
            signature: r.rest(),
        },
        RESP_CUSTOM_VARS => {
            let mut vars = BTreeMap::new();
            let text = r.rest_string();
            if !text.is_empty() {
                for pair in text.split(',') {
                    if let Some((k, v)) = pair.split_once(':') {
                        if !k.is_empty() {
                            vars.insert(k.to_string(), v.to_string());
                        }
                    }
                }
            }
            Frame::CustomVars { vars }
        }
        RESP_ADVERT_PATH => {
            let received_at = r.u32()?;
            let path_len = r.u8()?;
            let take = path_byte_length(path_len).min(r.remaining());
            Frame::AdvertPath {
                received_at,
                path_len,
                path: r.take(take)?,
            }
        }
        RESP_TUNING_PARAMS => Frame::TuningParams {
            rx_delay_base: r.u32()? as f64 / 1000.0,
            airtime_factor: r.u32()? as f64 / 1000.0,
        },
        RESP_STATS => match r.u8()? {
            STATS_TYPE_CORE => Frame::StatsCore {
                battery_mv: r.u16()?,
                uptime_secs: r.u32()?,
                err_flags: r.u16()?,
                queue_len: r.u8()?,
            },
            STATS_TYPE_RADIO => Frame::StatsRadio {
                noise_floor: r.i16()?,
                last_rssi: r.i8()?,
                last_snr: snr(r.i8()?),
                tx_air_secs: r.u32()?,
                rx_air_secs: r.u32()?,
            },
            STATS_TYPE_PACKETS => Frame::StatsPackets {
                recv: r.u32()?,
                sent: r.u32()?,
                sent_flood: r.u32()?,
                sent_direct: r.u32()?,
                recv_flood: r.u32()?,
                recv_direct: r.u32()?,
                recv_errors: r.u32()?,
            },
            _ => return Ok(None),
        },
        RESP_AUTO_ADD_CONFIG => Frame::AutoAddConfig {
            config: r.u8()?,
            max_hops: if r.remaining() > 0 { r.u8()? } else { 0 },
        },
        RESP_ALLOWED_REPEAT_FREQ => {
            let mut ranges = Vec::new();
            while r.remaining() >= 8 {
                ranges.push(FreqRange {
                    lower_khz: r.u32()?,
                    upper_khz: r.u32()?,
                });
            }
            Frame::AllowedRepeatFreq { ranges }
        }
        RESP_DEFAULT_FLOOD_SCOPE => {
            if r.remaining() < 31 + 16 {
                Frame::DefaultFloodScope {
                    name: None,
                    key: None,
                }
            } else {
                Frame::DefaultFloodScope {
                    name: Some(r.fixed_string(31)?),
                    key: Some(r.take(16)?),
                }
            }
        }
        RESP_CLI_REPLY => Frame::CliReply {
            text: r.rest_string(),
        },
        RESP_MCRS => {
            let payload = r.rest();
            if payload.is_empty() {
                return Ok(None);
            }
            Frame::Mcrs {
                sub: payload[0],
                payload,
            }
        }
        _ => return Ok(None),
    }))
}

fn decode_push(code: u8, r: &mut ByteReader<'_>) -> Result<Option<Frame>, ProtocolError> {
    Ok(Some(match code {
        PUSH_ADVERT => Frame::Advert {
            public_key: r.take(PUB_KEY_SIZE)?,
        },
        PUSH_PATH_UPDATED => Frame::PathUpdated {
            public_key: r.take(PUB_KEY_SIZE)?,
        },
        PUSH_SEND_CONFIRMED => Frame::SendConfirmed {
            ack_tag: r.u32()?,
            round_trip_ms: r.u32()?,
        },
        PUSH_MSG_WAITING => Frame::MsgWaiting,
        PUSH_MIRROR => {
            let length = r.u8()? as usize;
            Frame::Mirror {
                command: r.take(length)?,
                answer: r.rest(),
            }
        }
        PEER => {
            let kind = r.u8()?;
            if kind == PEER_HELLO {
                let version = r.u8()?;
                let side = if r.u8()? == 1 {
                    PeerSide::Computer
                } else {
                    PeerSide::Phone
                };
                Frame::PeerHello { version, side }
            } else if kind == PEER_ENTRY {
                let key_len = r.u8()? as usize;
                let key = from_utf8_nul(r.take_slice(key_len)?);
                Frame::PeerEntry {
                    key,
                    value: r.rest(),
                }
            } else {
                return Ok(None);
            }
        }
        PUSH_RAW_DATA => {
            let snr_val = snr(r.i8()?);
            let rssi = r.i8()?;
            r.skip(1)?;
            Frame::RawData {
                snr: snr_val,
                rssi,
                payload: r.rest(),
            }
        }
        PUSH_LOGIN_SUCCESS => {
            let admin_flag = r.u8()?;
            let prefix = r.take(PUB_KEY_PREFIX_SIZE)?;
            let server_time = if r.remaining() >= 4 {
                Some(r.u32()?)
            } else {
                None
            };
            let permissions = if r.remaining() >= 1 {
                Some(r.u8()?)
            } else {
                None
            };
            let firmware_level = if r.remaining() >= 1 {
                Some(r.u8()?)
            } else {
                None
            };
            Frame::LoginSuccess {
                admin_flag,
                prefix,
                server_time,
                permissions,
                firmware_level,
            }
        }
        PUSH_LOGIN_FAIL => {
            r.skip(1)?;
            Frame::LoginFail {
                prefix: r.take(PUB_KEY_PREFIX_SIZE)?,
            }
        }
        PUSH_STATUS_RESPONSE => {
            r.skip(1)?;
            let prefix = r.take(PUB_KEY_PREFIX_SIZE)?;
            Frame::StatusResponse {
                prefix,
                raw: r.rest(),
            }
        }
        PUSH_LOG_RX_DATA => Frame::LogRxData {
            snr: snr(r.i8()?),
            rssi: r.i8()?,
            raw: r.rest(),
        },
        PUSH_TRACE_DATA => {
            r.skip(1)?;
            let path_len = r.u8()? as usize;
            let flags = r.u8()?;
            let tag = r.u32()?;
            let auth = r.u32()?;
            let take = path_len.min(r.remaining());
            let hashes = r.take(take)?;
            let mut snrs = Vec::new();
            let count = path_len >> (flags & 0x03);
            for _ in 0..count {
                if r.remaining() == 0 {
                    break;
                }
                snrs.push(snr(r.i8()?));
            }
            if r.remaining() > 0 {
                snrs.push(snr(r.i8()?));
            }
            Frame::TraceData {
                flags,
                tag,
                auth,
                hashes,
                snrs,
            }
        }
        PUSH_NEW_ADVERT => Frame::NewAdvert {
            contact: read_contact(r)?,
        },
        PUSH_TELEMETRY_RESPONSE => {
            r.skip(1)?;
            let prefix = r.take(PUB_KEY_PREFIX_SIZE)?;
            let raw = r.rest();
            let readings = decode_lpp(&raw);
            Frame::TelemetryResponse {
                prefix,
                readings,
                raw,
            }
        }
        PUSH_BINARY_RESPONSE => {
            r.skip(1)?;
            Frame::BinaryResponse {
                tag: r.u32()?,
                data: r.rest(),
            }
        }
        PUSH_PATH_DISCOVERY_RESPONSE => {
            r.skip(1)?;
            let prefix = r.take(PUB_KEY_PREFIX_SIZE)?;
            let out_path_len = r.u8()?;
            let out_take = path_byte_length(out_path_len).min(r.remaining());
            let out_path = r.take(out_take)?;
            let in_path_len = r.u8()?;
            let in_take = path_byte_length(in_path_len).min(r.remaining());
            let in_path = r.take(in_take)?;
            Frame::PathDiscoveryResponse {
                prefix,
                out_path_len,
                out_path,
                in_path_len,
                in_path,
            }
        }
        PUSH_CONTROL_DATA => Frame::ControlData {
            snr: snr(r.i8()?),
            rssi: r.i8()?,
            path_len: r.u8()?,
            payload: r.rest(),
        },
        PUSH_CONTACT_DELETED => Frame::ContactDeleted {
            public_key: r.take(PUB_KEY_SIZE)?,
        },
        PUSH_CONTACTS_FULL => Frame::ContactsFull,
        PUSH_MCRS => {
            let payload = r.rest();
            if payload.is_empty() {
                return Ok(None);
            }
            Frame::McrsPush {
                sub: payload[0],
                payload,
            }
        }
        _ => return Ok(None),
    }))
}

/// Decodes a companion frame; unknown or truncated frames return `Frame::Unknown`.
pub fn decode_frame(bytes: &[u8]) -> Frame {
    if bytes.is_empty() {
        return Frame::Unknown {
            code: -1,
            raw: Vec::new(),
        };
    }
    let code = bytes[0];
    let mut r = ByteReader::new(&bytes[1..]);
    let decoded = if is_push_code(code) {
        decode_push(code, &mut r)
    } else {
        decode_response(code, &mut r)
    };
    match decoded {
        Ok(Some(frame)) => frame,
        _ => Frame::Unknown {
            code: code as i32,
            raw: bytes.to_vec(),
        },
    }
}
