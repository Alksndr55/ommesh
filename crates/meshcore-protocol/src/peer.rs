//! Peer-to-peer relay frames between two apps sharing one radio through a phone.

use serde::{Deserialize, Serialize};

use crate::bytes::ProtocolError;
use crate::codes::{KEEP_MIRRORS, PEER, PEER_ENTRY, PEER_KEEP, PEER_SAVED};

pub const READ_MARK_PREFIX: &str = "r:";
pub const SETTING_PREFIX: &str = "s:";

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub enum PeerSide {
    Phone,
    Computer,
}

pub fn peer_keep() -> Vec<u8> {
    vec![PEER, PEER_KEEP, KEEP_MIRRORS]
}

pub fn peer_saved(n: u32, m: u32) -> Vec<u8> {
    let mut out = Vec::with_capacity(10);
    out.push(PEER);
    out.push(PEER_SAVED);
    out.extend_from_slice(&n.to_le_bytes());
    out.extend_from_slice(&m.to_le_bytes());
    out
}

pub fn peer_entry(key: &str, value: &[u8]) -> Result<Vec<u8>, ProtocolError> {
    let name = key.as_bytes();
    if name.len() > 255 {
        return Err(ProtocolError(format!(
            "an entry's key is {} bytes, longer than 255",
            name.len()
        )));
    }
    let mut out = Vec::with_capacity(3 + name.len() + value.len());
    out.push(PEER);
    out.push(PEER_ENTRY);
    out.push(name.len() as u8);
    out.extend_from_slice(name);
    out.extend_from_slice(value);
    Ok(out)
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ReadMark {
    pub timestamp: u32,
    pub hash: u32,
}

pub fn read_mark_value(mark: ReadMark) -> [u8; 8] {
    let mut out = [0u8; 8];
    out[..4].copy_from_slice(&mark.timestamp.to_le_bytes());
    out[4..8].copy_from_slice(&mark.hash.to_le_bytes());
    out
}

pub fn read_mark_of(value: &[u8]) -> Option<ReadMark> {
    if value.len() < 8 {
        return None;
    }
    Some(ReadMark {
        timestamp: u32::from_le_bytes([value[0], value[1], value[2], value[3]]),
        hash: u32::from_le_bytes([value[4], value[5], value[6], value[7]]),
    })
}

/// FNV-1a 32-bit over UTF-8 bytes.
pub fn text_hash(text: &str) -> u32 {
    let mut hash: u32 = 0x811c_9dc5;
    for &byte in text.as_bytes() {
        hash ^= byte as u32;
        hash = hash.wrapping_mul(0x0100_0193);
    }
    hash
}
