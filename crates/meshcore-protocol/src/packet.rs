//! Over-the-air raw packet and advert parsing (`PUSH_LOG_RX_DATA`).

use serde::{Deserialize, Serialize};

use crate::bytes::{path_byte_length, path_hash_count, to_hex, ByteReader};
use crate::codes::MAX_PATH_SIZE;

// Low two bits of the header.
pub const ROUTE_TYPE_TRANSPORT_FLOOD: u8 = 0;
pub const ROUTE_TYPE_FLOOD: u8 = 1;
pub const ROUTE_TYPE_DIRECT: u8 = 2;
pub const ROUTE_TYPE_TRANSPORT_DIRECT: u8 = 3;

// Bits 2..5 of the header.
pub const PAYLOAD_TYPE_REQ: u8 = 0;
pub const PAYLOAD_TYPE_RESPONSE: u8 = 1;
pub const PAYLOAD_TYPE_TXT_MSG: u8 = 2;
pub const PAYLOAD_TYPE_ACK: u8 = 3;
pub const PAYLOAD_TYPE_ADVERT: u8 = 4;
pub const PAYLOAD_TYPE_GROUP_TEXT: u8 = 5;
pub const PAYLOAD_TYPE_GROUP_DATA: u8 = 6;
pub const PAYLOAD_TYPE_ANON_REQ: u8 = 7;
pub const PAYLOAD_TYPE_PATH: u8 = 8;
pub const PAYLOAD_TYPE_TRACE: u8 = 9;
pub const PAYLOAD_TYPE_MULTIPART: u8 = 10;
pub const PAYLOAD_TYPE_CONTROL: u8 = 11;
pub const PAYLOAD_TYPE_RAW_CUSTOM: u8 = 15;

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RawPacket {
    pub header: u8,
    pub route_type: u8,
    pub payload_type: u8,
    pub payload_version: u8,
    pub flood: bool,
    pub transport_codes: Option<[u16; 2]>,
    pub path: Vec<String>,
    pub payload: Vec<u8>,
}

/// Parses a raw on-air packet; `None` when malformed.
pub fn parse_raw_packet(raw: &[u8]) -> Option<RawPacket> {
    if raw.len() < 2 {
        return None;
    }
    let header = raw[0];
    let route_type = header & 0x03;
    let transport =
        route_type == ROUTE_TYPE_TRANSPORT_FLOOD || route_type == ROUTE_TYPE_TRANSPORT_DIRECT;
    let mut i = 1;
    let transport_codes = if transport {
        if raw.len() < 6 {
            return None;
        }
        let c0 = u16::from_le_bytes([raw[1], raw[2]]);
        let c1 = u16::from_le_bytes([raw[3], raw[4]]);
        i = 5;
        Some([c0, c1])
    } else {
        None
    };

    let path_len = raw[i];
    i += 1;
    let count = path_hash_count(path_len);
    let size = ((path_len >> 6) as usize) + 1;
    let bytes = path_byte_length(path_len);
    if bytes > MAX_PATH_SIZE || i + bytes >= raw.len() {
        return None;
    }
    let mut path = Vec::with_capacity(count);
    for h in 0..count {
        path.push(to_hex(&raw[i + h * size..i + (h + 1) * size]));
    }
    i += bytes;

    Some(RawPacket {
        header,
        route_type,
        payload_type: (header >> 2) & 0x0f,
        payload_version: (header >> 6) & 0x03,
        flood: route_type == ROUTE_TYPE_FLOOD || route_type == ROUTE_TYPE_TRANSPORT_FLOOD,
        transport_codes,
        path,
        payload: raw[i..].to_vec(),
    })
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Advert {
    pub key: String,
    pub timestamp: u32,
    #[serde(rename = "type")]
    pub kind: u8,
    pub name: String,
    pub lat: Option<f64>,
    pub lon: Option<f64>,
}

/// Parses an advert payload; `None` when truncated.
pub fn parse_advert(payload: &[u8]) -> Option<Advert> {
    if payload.len() < 32 + 4 + 64 + 1 {
        return None;
    }
    let mut r = ByteReader::new(payload);
    let key = to_hex(r.take_slice(32).ok()?);
    let timestamp = r.u32().ok()?;
    r.skip(64).ok()?;
    let flags = r.u8().ok()?;
    let (lat, lon) = if flags & 0x10 != 0 {
        (Some(r.i32().ok()? as f64 / 1e6), Some(r.i32().ok()? as f64 / 1e6))
    } else {
        (None, None)
    };
    if flags & 0x20 != 0 {
        r.skip(2).ok()?;
    }
    if flags & 0x40 != 0 {
        r.skip(2).ok()?;
    }
    let name = if flags & 0x80 != 0 {
        r.rest_string().trim_end_matches('\0').to_string()
    } else {
        String::new()
    };
    Some(Advert {
        key,
        timestamp,
        kind: flags & 0x0f,
        name,
        lat,
        lon,
    })
}
