//! Builders for every command the companion firmware handles.
//!
//! Layouts match `handleCmdFrame` in the firmware byte for byte.

use serde::{Deserialize, Serialize};

use crate::bytes::{ByteWriter, ProtocolError};
use crate::codes::*;
use crate::mcrs::{encode_send_peer_data_body, SUB_INFO, SUB_SEND_PEER_DATA, SUB_SYNC_PEER_DATA};

pub const SIGN_CHUNK: usize = 128;

fn check_key(public_key: &[u8]) -> Result<&[u8], ProtocolError> {
    if public_key.len() != PUB_KEY_SIZE {
        return Err(ProtocolError(format!(
            "a public key is {PUB_KEY_SIZE} bytes, got {}",
            public_key.len()
        )));
    }
    Ok(public_key)
}

fn check_prefix(p: &[u8]) -> Result<&[u8], ProtocolError> {
    if p.len() < PUB_KEY_PREFIX_SIZE {
        return Err(ProtocolError(format!(
            "a key prefix is {PUB_KEY_PREFIX_SIZE} bytes, got {}",
            p.len()
        )));
    }
    Ok(&p[..PUB_KEY_PREFIX_SIZE])
}

pub fn assert_text_fits(text: &str, reserve: usize) -> Result<&[u8], ProtocolError> {
    let bytes = text.as_bytes();
    if bytes.len() + reserve > MAX_TEXT_LEN {
        return Err(ProtocolError(format!(
            "message is {} bytes; the radio carries at most {}",
            bytes.len(),
            MAX_TEXT_LEN.saturating_sub(reserve)
        )));
    }
    Ok(bytes)
}

pub fn device_query(app_version: u8) -> Vec<u8> {
    let mut w = ByteWriter::new();
    w.u8(CMD_DEVICE_QUERY).u8(app_version);
    w.into_bytes()
}

pub fn app_start(app_name: &str) -> Vec<u8> {
    let mut w = ByteWriter::new();
    w.u8(CMD_APP_START).zeros(7).string(app_name);
    w.into_bytes()
}

pub fn send_text_message(
    recipient_prefix: &[u8],
    text: &str,
    txt_type: u8,
    attempt: u8,
    timestamp: u32,
) -> Result<Vec<u8>, ProtocolError> {
    let mut w = ByteWriter::new();
    w.u8(CMD_SEND_TXT_MSG)
        .u8(txt_type)
        .u8(attempt)
        .u32(timestamp)
        .bytes(check_prefix(recipient_prefix)?)
        .bytes(assert_text_fits(text, 0)?);
    Ok(w.into_bytes())
}

pub fn send_channel_text_message(
    channel_index: u8,
    text: &str,
    timestamp: u32,
    sender_name: Option<&str>,
) -> Result<Vec<u8>, ProtocolError> {
    let reserve = sender_name.map(|n| n.len() + 2).unwrap_or(0);
    let mut w = ByteWriter::new();
    w.u8(CMD_SEND_CHANNEL_TXT_MSG)
        .u8(TXT_TYPE_PLAIN)
        .u8(channel_index)
        .u32(timestamp)
        .bytes(assert_text_fits(text, reserve)?);
    Ok(w.into_bytes())
}

pub fn get_contacts(since: Option<u32>) -> Vec<u8> {
    let mut w = ByteWriter::new();
    w.u8(CMD_GET_CONTACTS);
    if let Some(s) = since {
        w.u32(s);
    }
    w.into_bytes()
}

pub fn get_device_time() -> Vec<u8> {
    vec![CMD_GET_DEVICE_TIME]
}

pub fn set_device_time(unix_seconds: u32) -> Vec<u8> {
    let mut w = ByteWriter::new();
    w.u8(CMD_SET_DEVICE_TIME).u32(unix_seconds);
    w.into_bytes()
}

pub fn send_self_advert(flood: bool) -> Vec<u8> {
    vec![CMD_SEND_SELF_ADVERT, if flood { 1 } else { 0 }]
}

pub fn set_advert_name(name: &str) -> Vec<u8> {
    let mut w = ByteWriter::new();
    w.u8(CMD_SET_ADVERT_NAME).string(name);
    w.into_bytes()
}

pub fn set_advert_lat_lon(lat: f64, lon: f64) -> Vec<u8> {
    let mut w = ByteWriter::new();
    w.u8(CMD_SET_ADVERT_LAT_LON)
        .i32((lat * 1e6).round() as i32)
        .i32((lon * 1e6).round() as i32);
    w.into_bytes()
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ContactRecordInput {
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
    pub last_mod: Option<u32>,
}

pub fn add_update_contact(c: &ContactRecordInput) -> Result<Vec<u8>, ProtocolError> {
    let mut path = [0u8; MAX_PATH_SIZE];
    let copy = c.out_path.len().min(MAX_PATH_SIZE);
    path[..copy].copy_from_slice(&c.out_path[..copy]);
    let mut w = ByteWriter::new();
    w.u8(CMD_ADD_UPDATE_CONTACT)
        .bytes(check_key(&c.public_key)?)
        .u8(c.kind)
        .u8(c.flags)
        .u8(c.out_path_len)
        .bytes(&path)
        .fixed_string(&c.name, 32)
        .u32(c.last_advert)
        .i32((c.lat * 1e6).round() as i32)
        .i32((c.lon * 1e6).round() as i32);
    if let Some(last_mod) = c.last_mod {
        w.u32(last_mod);
    }
    Ok(w.into_bytes())
}

pub fn remove_contact(public_key: &[u8]) -> Result<Vec<u8>, ProtocolError> {
    let mut w = ByteWriter::new();
    w.u8(CMD_REMOVE_CONTACT).bytes(check_key(public_key)?);
    Ok(w.into_bytes())
}

pub fn reset_path(public_key: &[u8]) -> Result<Vec<u8>, ProtocolError> {
    let mut w = ByteWriter::new();
    w.u8(CMD_RESET_PATH).bytes(check_key(public_key)?);
    Ok(w.into_bytes())
}

pub fn share_contact(public_key: &[u8]) -> Result<Vec<u8>, ProtocolError> {
    let mut w = ByteWriter::new();
    w.u8(CMD_SHARE_CONTACT).bytes(check_key(public_key)?);
    Ok(w.into_bytes())
}

pub fn get_contact_by_key(public_key: &[u8]) -> Result<Vec<u8>, ProtocolError> {
    let mut w = ByteWriter::new();
    w.u8(CMD_GET_CONTACT_BY_KEY).bytes(check_key(public_key)?);
    Ok(w.into_bytes())
}

pub fn export_contact(public_key: Option<&[u8]>) -> Result<Vec<u8>, ProtocolError> {
    let mut w = ByteWriter::new();
    w.u8(CMD_EXPORT_CONTACT);
    if let Some(pk) = public_key {
        w.bytes(check_key(pk)?);
    }
    Ok(w.into_bytes())
}

pub fn import_contact(advert: &[u8]) -> Vec<u8> {
    let mut w = ByteWriter::new();
    w.u8(CMD_IMPORT_CONTACT).bytes(advert);
    w.into_bytes()
}

pub fn sync_next_message() -> Vec<u8> {
    vec![CMD_SYNC_NEXT_MESSAGE]
}

#[derive(Clone, Copy, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RadioParams {
    pub frequency_khz: f64,
    pub bandwidth_hz: f64,
    pub spreading_factor: u8,
    pub coding_rate: u8,
    pub repeat: Option<bool>,
}

pub fn set_radio_params(p: &RadioParams) -> Vec<u8> {
    let mut w = ByteWriter::new();
    w.u8(CMD_SET_RADIO_PARAMS)
        .u32(p.frequency_khz.round() as u32)
        .u32(p.bandwidth_hz.round() as u32)
        .u8(p.spreading_factor)
        .u8(p.coding_rate);
    if let Some(repeat) = p.repeat {
        w.u8(if repeat { 1 } else { 0 });
    }
    w.into_bytes()
}

pub fn set_radio_tx_power(dbm: i8) -> Vec<u8> {
    let mut w = ByteWriter::new();
    w.u8(CMD_SET_RADIO_TX_POWER).i8(dbm);
    w.into_bytes()
}

pub fn get_tuning_params() -> Vec<u8> {
    vec![CMD_GET_TUNING_PARAMS]
}

pub fn set_tuning_params(rx_delay_base: f64, airtime_factor: f64) -> Vec<u8> {
    let mut w = ByteWriter::new();
    w.u8(CMD_SET_TUNING_PARAMS)
        .u32((rx_delay_base * 1000.0).round() as u32)
        .u32((airtime_factor * 1000.0).round() as u32);
    w.into_bytes()
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct OtherParams {
    pub manual_add_contacts: u8,
    pub telemetry_mode_base: u8,
    pub telemetry_mode_location: u8,
    pub telemetry_mode_environment: u8,
    pub advert_loc_policy: u8,
    pub multi_acks: u8,
}

pub fn set_other_params(p: &OtherParams) -> Vec<u8> {
    let modes = (p.telemetry_mode_environment << 4)
        | (p.telemetry_mode_location << 2)
        | (p.telemetry_mode_base & 0x03);
    let mut w = ByteWriter::new();
    w.u8(CMD_SET_OTHER_PARAMS)
        .u8(p.manual_add_contacts)
        .u8(modes)
        .u8(p.advert_loc_policy)
        .u8(p.multi_acks);
    w.into_bytes()
}

pub fn set_path_hash_mode(mode: u8) -> Vec<u8> {
    vec![CMD_SET_PATH_HASH_MODE, 0, mode]
}

pub fn reboot() -> Vec<u8> {
    let mut w = ByteWriter::new();
    w.u8(CMD_REBOOT).string("reboot");
    w.into_bytes()
}

pub fn factory_reset() -> Vec<u8> {
    let mut w = ByteWriter::new();
    w.u8(CMD_FACTORY_RESET).string("reset");
    w.into_bytes()
}

pub fn get_batt_and_storage() -> Vec<u8> {
    vec![CMD_GET_BATT_AND_STORAGE]
}

pub fn get_channel(index: u8) -> Vec<u8> {
    vec![CMD_GET_CHANNEL, index]
}

pub fn set_channel(index: u8, name: &str, secret: &[u8]) -> Result<Vec<u8>, ProtocolError> {
    if secret.len() != 16 {
        return Err(ProtocolError(format!(
            "a channel secret is 16 bytes, got {}",
            secret.len()
        )));
    }
    let mut w = ByteWriter::new();
    w.u8(CMD_SET_CHANNEL)
        .u8(index)
        .fixed_string(name, 32)
        .bytes(secret);
    Ok(w.into_bytes())
}

pub fn send_login(public_key: &[u8], password: &str) -> Result<Vec<u8>, ProtocolError> {
    let bytes = password.as_bytes();
    if bytes.len() > MAX_PASSWORD_LEN {
        return Err(ProtocolError(format!(
            "a password is at most {MAX_PASSWORD_LEN} bytes; the node would only check the first {MAX_PASSWORD_LEN}"
        )));
    }
    let mut w = ByteWriter::new();
    w.u8(CMD_SEND_LOGIN)
        .bytes(check_key(public_key)?)
        .bytes(bytes);
    Ok(w.into_bytes())
}

pub fn send_cli_command(
    recipient_prefix: &[u8],
    text: &str,
    timestamp: u32,
) -> Result<Vec<u8>, ProtocolError> {
    send_text_message(recipient_prefix, text, TXT_TYPE_CLI_DATA, 0, timestamp)
}

pub fn neighbours_request(
    count: u8,
    offset: u16,
    order: u8,
    prefix_length: u8,
    random: [u8; 4],
) -> Vec<u8> {
    let mut w = ByteWriter::new();
    w.u8(REQ_GET_NEIGHBOURS)
        .u8(0)
        .u8(count)
        .u16(offset)
        .u8(order)
        .u8(prefix_length)
        .bytes(&random);
    w.into_bytes()
}

pub fn access_list_request() -> Vec<u8> {
    vec![REQ_GET_ACCESS_LIST, 0, 0]
}

pub fn owner_info_request() -> Vec<u8> {
    vec![REQ_GET_OWNER_INFO]
}

pub fn mcrs_node_request(sub: u8, payload: Option<&[u8]>) -> Vec<u8> {
    let mut w = ByteWriter::new();
    w.u8(REQ_MCRS).u8(sub);
    if let Some(p) = payload {
        if !p.is_empty() {
            w.bytes(p);
        }
    }
    w.into_bytes()
}

pub fn mcrs_node_info_request() -> Vec<u8> {
    mcrs_node_request(SUB_INFO, None)
}

pub fn avg_min_max_request(start_secs_ago: u32, end_secs_ago: u32) -> Vec<u8> {
    let mut w = ByteWriter::new();
    w.u8(REQ_GET_AVG_MIN_MAX)
        .u32(start_secs_ago)
        .u32(end_secs_ago)
        .u8(0)
        .u8(0);
    w.into_bytes()
}

pub fn logout(public_key: &[u8]) -> Result<Vec<u8>, ProtocolError> {
    let mut w = ByteWriter::new();
    w.u8(CMD_LOGOUT).bytes(check_key(public_key)?);
    Ok(w.into_bytes())
}

pub fn has_connection(public_key: &[u8]) -> Result<Vec<u8>, ProtocolError> {
    let mut w = ByteWriter::new();
    w.u8(CMD_HAS_CONNECTION).bytes(check_key(public_key)?);
    Ok(w.into_bytes())
}

pub fn send_status_req(public_key: &[u8]) -> Result<Vec<u8>, ProtocolError> {
    let mut w = ByteWriter::new();
    w.u8(CMD_SEND_STATUS_REQ).bytes(check_key(public_key)?);
    Ok(w.into_bytes())
}

pub fn send_telemetry_req(public_key: Option<&[u8]>) -> Result<Vec<u8>, ProtocolError> {
    let mut w = ByteWriter::new();
    w.u8(CMD_SEND_TELEMETRY_REQ).zeros(3);
    if let Some(pk) = public_key {
        w.bytes(check_key(pk)?);
    }
    Ok(w.into_bytes())
}

pub fn send_binary_req(public_key: &[u8], request: &[u8]) -> Result<Vec<u8>, ProtocolError> {
    let mut w = ByteWriter::new();
    w.u8(CMD_SEND_BINARY_REQ)
        .bytes(check_key(public_key)?)
        .bytes(request);
    Ok(w.into_bytes())
}

pub fn send_anon_req(public_key: &[u8], request: &[u8]) -> Result<Vec<u8>, ProtocolError> {
    let mut w = ByteWriter::new();
    w.u8(CMD_SEND_ANON_REQ)
        .bytes(check_key(public_key)?)
        .bytes(request);
    Ok(w.into_bytes())
}

pub fn send_trace_path(tag: u32, auth: u32, flags: u8, path: &[u8]) -> Vec<u8> {
    let mut w = ByteWriter::new();
    w.u8(CMD_SEND_TRACE_PATH)
        .u32(tag)
        .u32(auth)
        .u8(flags)
        .bytes(path);
    w.into_bytes()
}

pub fn send_path_discovery_req(public_key: &[u8]) -> Result<Vec<u8>, ProtocolError> {
    let mut w = ByteWriter::new();
    w.u8(CMD_SEND_PATH_DISCOVERY_REQ)
        .u8(0)
        .bytes(check_key(public_key)?);
    Ok(w.into_bytes())
}

pub fn get_stats(stats_type: u8) -> Vec<u8> {
    vec![CMD_GET_STATS, stats_type]
}

pub fn send_control_data(payload: &[u8]) -> Vec<u8> {
    let mut w = ByteWriter::new();
    w.u8(CMD_SEND_CONTROL_DATA).bytes(payload);
    w.into_bytes()
}

pub fn node_discover_request(tag: u32, filter: u8, prefix_only: bool, since: u32) -> Vec<u8> {
    let mut w = ByteWriter::new();
    w.u8(CTL_NODE_DISCOVER_REQ | if prefix_only { 1 } else { 0 })
        .u8(filter)
        .u32(tag)
        .u32(since);
    w.into_bytes()
}

pub fn get_advert_path(public_key: &[u8]) -> Result<Vec<u8>, ProtocolError> {
    let mut w = ByteWriter::new();
    w.u8(CMD_GET_ADVERT_PATH)
        .u8(0)
        .bytes(check_key(public_key)?);
    Ok(w.into_bytes())
}

pub fn set_device_pin(pin: u32) -> Vec<u8> {
    let mut w = ByteWriter::new();
    w.u8(CMD_SET_DEVICE_PIN).u32(pin);
    w.into_bytes()
}

pub fn get_custom_vars() -> Vec<u8> {
    vec![CMD_GET_CUSTOM_VARS]
}

pub fn run_cli_command(text: &str) -> Vec<u8> {
    let mut w = ByteWriter::new();
    w.u8(CMD_RUN_CLI_COMMAND).string(text);
    w.into_bytes()
}

pub fn mcrs_command(sub: u8, payload: Option<&[u8]>) -> Vec<u8> {
    let mut w = ByteWriter::new();
    w.u8(CMD_MCRS).u8(sub);
    if let Some(p) = payload {
        if !p.is_empty() {
            w.bytes(p);
        }
    }
    w.into_bytes()
}

pub fn mcrs_info() -> Vec<u8> {
    mcrs_command(SUB_INFO, None)
}

pub fn send_peer_data(
    recipient_prefix: &[u8],
    app_id: u16,
    payload: &[u8],
    attempt: u8,
    timestamp: u32,
) -> Result<Vec<u8>, ProtocolError> {
    let body = encode_send_peer_data_body(recipient_prefix, app_id, payload, attempt, timestamp)?;
    Ok(mcrs_command(SUB_SEND_PEER_DATA, Some(&body)))
}

pub fn sync_peer_data() -> Vec<u8> {
    mcrs_command(SUB_SYNC_PEER_DATA, None)
}

pub fn set_custom_var(name: &str, value: &str) -> Vec<u8> {
    let mut w = ByteWriter::new();
    w.u8(CMD_SET_CUSTOM_VAR).string(&format!("{name}:{value}"));
    w.into_bytes()
}

pub fn set_auto_add_config(config: u8, max_hops: Option<u8>) -> Vec<u8> {
    let mut w = ByteWriter::new();
    w.u8(CMD_SET_AUTO_ADD_CONFIG).u8(config);
    if let Some(m) = max_hops {
        w.u8(m);
    }
    w.into_bytes()
}

pub fn get_auto_add_config() -> Vec<u8> {
    vec![CMD_GET_AUTO_ADD_CONFIG]
}

pub fn get_allowed_repeat_freq() -> Vec<u8> {
    vec![CMD_GET_ALLOWED_REPEAT_FREQ]
}

pub fn set_flood_scope(region_key: Option<&[u8]>) -> Result<Vec<u8>, ProtocolError> {
    let mut w = ByteWriter::new();
    w.u8(CMD_SET_FLOOD_SCOPE_KEY).u8(0);
    if let Some(key) = region_key {
        if key.len() != 16 {
            return Err(ProtocolError(format!(
                "a region key is 16 bytes, got {}",
                key.len()
            )));
        }
        w.bytes(key);
    }
    Ok(w.into_bytes())
}

pub fn set_flood_unscoped() -> Vec<u8> {
    vec![CMD_SET_FLOOD_SCOPE_KEY, 1]
}

pub fn set_default_flood_scope(region: Option<(&str, &[u8])>) -> Result<Vec<u8>, ProtocolError> {
    let mut w = ByteWriter::new();
    w.u8(CMD_SET_DEFAULT_FLOOD_SCOPE);
    if let Some((name, key)) = region {
        let len = name.len();
        if len == 0 || len > 30 {
            return Err(ProtocolError(format!(
                "a region name is 1 to 30 bytes, got {len}"
            )));
        }
        if key.len() != 16 {
            return Err(ProtocolError(format!(
                "a region key is 16 bytes, got {}",
                key.len()
            )));
        }
        w.fixed_string(name, 31).bytes(key);
    }
    Ok(w.into_bytes())
}

pub fn get_default_flood_scope() -> Vec<u8> {
    vec![CMD_GET_DEFAULT_FLOOD_SCOPE]
}

pub fn encoded_path_len(path: &[u8], hash_size: usize) -> Result<u8, ProtocolError> {
    if !(1..=3).contains(&hash_size) || path.len() % hash_size != 0 {
        return Err(ProtocolError(format!(
            "a path of {} bytes is not made of {hash_size}-byte hops",
            path.len()
        )));
    }
    let hops = path.len() / hash_size;
    if hops > 63 {
        return Err(ProtocolError("a path is at most 63 hops".into()));
    }
    Ok((((hash_size - 1) << 6) | hops) as u8)
}

pub fn send_raw_data(path: &[u8], payload: &[u8], hash_size: usize) -> Result<Vec<u8>, ProtocolError> {
    if payload.len() < 4 {
        return Err(ProtocolError("a raw payload is at least 4 bytes".into()));
    }
    let mut w = ByteWriter::new();
    w.u8(CMD_SEND_RAW_DATA)
        .u8(encoded_path_len(path, hash_size)?)
        .bytes(path)
        .bytes(payload);
    Ok(w.into_bytes())
}

pub fn send_channel_data(
    channel_index: u8,
    data_type: u16,
    payload: &[u8],
    path: Option<&[u8]>,
    hash_size: usize,
) -> Result<Vec<u8>, ProtocolError> {
    let mut w = ByteWriter::new();
    w.u8(CMD_SEND_CHANNEL_DATA).u8(channel_index);
    if let Some(p) = path {
        w.u8(encoded_path_len(p, hash_size)?).bytes(p);
    } else {
        w.u8(OUT_PATH_UNKNOWN);
    }
    w.u16(data_type).bytes(payload);
    Ok(w.into_bytes())
}

pub fn export_private_key() -> Vec<u8> {
    vec![CMD_EXPORT_PRIVATE_KEY]
}

pub fn import_private_key(private_key: &[u8]) -> Result<Vec<u8>, ProtocolError> {
    if private_key.len() != 64 {
        return Err(ProtocolError(format!(
            "a private key is 64 bytes, got {}",
            private_key.len()
        )));
    }
    let mut w = ByteWriter::new();
    w.u8(CMD_IMPORT_PRIVATE_KEY).bytes(private_key);
    Ok(w.into_bytes())
}

pub fn sign_start() -> Vec<u8> {
    vec![CMD_SIGN_START]
}

pub fn sign_data(piece: &[u8]) -> Result<Vec<u8>, ProtocolError> {
    if piece.is_empty() || piece.len() > SIGN_CHUNK {
        return Err(ProtocolError(format!(
            "a piece to sign is 1 to {SIGN_CHUNK} bytes, got {}",
            piece.len()
        )));
    }
    let mut w = ByteWriter::new();
    w.u8(CMD_SIGN_DATA).bytes(piece);
    Ok(w.into_bytes())
}

pub fn sign_finish() -> Vec<u8> {
    vec![CMD_SIGN_FINISH]
}
