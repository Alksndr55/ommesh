//! Channel and direct message reactions (datagram and MeshCore One text forms).

use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use unicode_segmentation::UnicodeSegmentation;

use crate::bytes::ProtocolError;

pub use crate::codes::REACTION_DATA_TYPE;

const KIND_UNSTAMPED: u8 = 1;
const KIND_REACTION: u8 = 2;
pub const MESSAGE_HASH_SIZE: usize = 5;
const MAX_EMOJI_BYTES: usize = 32;
const MAX_NAME_BYTES: usize = 32;

const CROCKFORD: &[u8; 32] = b"0123456789ABCDEFGHJKMNPQRSTVWXYZ";

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Reaction {
    pub target: Vec<u8>,
    pub emoji: String,
    pub by: String,
    pub stamp: u32,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct TextReaction {
    pub emoji: String,
    pub to: String,
    pub target: Vec<u8>,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DirectReaction {
    pub emoji: String,
    pub target: Vec<u8>,
}

/// First 5 bytes of SHA-256 over UTF-8 `text` and little-endian `timestamp`.
pub fn message_hash(text: &str, timestamp: u32) -> [u8; MESSAGE_HASH_SIZE] {
    let mut hasher = Sha256::new();
    hasher.update(text.as_bytes());
    hasher.update(timestamp.to_le_bytes());
    let digest = hasher.finalize();
    let mut out = [0u8; MESSAGE_HASH_SIZE];
    out.copy_from_slice(&digest[..MESSAGE_HASH_SIZE]);
    out
}

pub fn encode_reaction(reaction: &Reaction) -> Result<Vec<u8>, ProtocolError> {
    if reaction.target.len() != MESSAGE_HASH_SIZE {
        return Err(ProtocolError(format!(
            "a message hash is {MESSAGE_HASH_SIZE} bytes"
        )));
    }
    let emoji = reaction.emoji.as_bytes();
    let by = reaction.by.as_bytes();
    if emoji.len() > MAX_EMOJI_BYTES {
        return Err(ProtocolError("not one emoji".into()));
    }
    if by.is_empty() || by.len() > MAX_NAME_BYTES {
        return Err(ProtocolError(
            "a reaction needs its sender's name".into(),
        ));
    }
    let mut out = Vec::with_capacity(1 + MESSAGE_HASH_SIZE + 4 + 1 + emoji.len() + by.len());
    out.push(KIND_REACTION);
    out.extend_from_slice(&reaction.target);
    out.extend_from_slice(&reaction.stamp.to_le_bytes());
    out.push(emoji.len() as u8);
    out.extend_from_slice(emoji);
    out.extend_from_slice(by);
    Ok(out)
}

pub fn decode_reaction(data: &[u8]) -> Option<Reaction> {
    let first = *data.first()?;
    let stamped = first == KIND_REACTION;
    if !stamped && first != KIND_UNSTAMPED {
        return None;
    }
    let at = 1 + MESSAGE_HASH_SIZE + if stamped { 4 } else { 0 };
    if data.len() < at + 2 {
        return None;
    }
    let length = data[at] as usize;
    let start = at + 1;
    if start + length > data.len() {
        return None;
    }
    let name_len = data.len() - start - length;
    if length > MAX_EMOJI_BYTES || name_len < 1 || name_len > MAX_NAME_BYTES {
        return None;
    }
    let emoji = std::str::from_utf8(&data[start..start + length]).ok()?;
    let by = std::str::from_utf8(&data[start + length..]).ok()?;
    if by.contains('\0') || (!emoji.is_empty() && !looks_like_emoji(emoji)) {
        return None;
    }
    let stamp = if stamped {
        u32::from_le_bytes([
            data[1 + MESSAGE_HASH_SIZE],
            data[2 + MESSAGE_HASH_SIZE],
            data[3 + MESSAGE_HASH_SIZE],
            data[4 + MESSAGE_HASH_SIZE],
        ])
    } else {
        0
    };
    Some(Reaction {
        target: data[1..1 + MESSAGE_HASH_SIZE].to_vec(),
        emoji: emoji.to_string(),
        by: by.to_string(),
        stamp,
    })
}

/// Five bytes as eight lowercase letters of Crockford's base 32.
pub fn crockford(bytes: &[u8]) -> String {
    let mut bits: u32 = 0;
    let mut value: u32 = 0;
    let mut out = String::new();
    for &b in bytes {
        value = ((value << 8) | b as u32) & 0xffff;
        bits += 8;
        while bits >= 5 {
            let idx = ((value >> (bits - 5)) & 31) as usize;
            out.push((CROCKFORD[idx] as char).to_ascii_lowercase());
            bits -= 5;
        }
    }
    if bits > 0 {
        let idx = ((value << (5 - bits)) & 31) as usize;
        out.push((CROCKFORD[idx] as char).to_ascii_lowercase());
    }
    out
}

pub fn from_crockford(text: &str) -> Option<[u8; MESSAGE_HASH_SIZE]> {
    let mut out = [0u8; MESSAGE_HASH_SIZE];
    let mut bits: u32 = 0;
    let mut value: u32 = 0;
    let mut at = 0usize;
    for ch in text.chars() {
        let mapped = match ch.to_ascii_uppercase() {
            'O' => '0',
            'I' | 'L' => '1',
            c => c,
        };
        if !mapped.is_ascii() {
            return None;
        }
        let digit = CROCKFORD.iter().position(|&c| c == mapped as u8)? as u32;
        value = ((value << 5) | digit) & 0xffff;
        bits += 5;
        if bits >= 8 {
            if at >= MESSAGE_HASH_SIZE {
                return None;
            }
            out[at] = ((value >> (bits - 8)) & 0xff) as u8;
            at += 1;
            bits -= 8;
        }
    }
    if at == MESSAGE_HASH_SIZE {
        Some(out)
    } else {
        None
    }
}

fn is_crockford_hash_str(s: &str) -> bool {
    s.len() == 8 && s.bytes().all(|b| b.is_ascii_alphanumeric())
}

/// Parses MeshCore One's channel text reaction (`@[Name]👍\n<hash>` or legacy `👍@[Name]\n<hash>`).
pub fn parse_text_reaction(text: &str) -> Option<TextReaction> {
    let (line1, line2) = text.split_once('\n')?;
    if line2.contains('\n') || !is_crockford_hash_str(line2) {
        return None;
    }
    let (to, emoji) = if let Some(rest) = line1.strip_prefix("@[") {
        let close = rest.find(']')?;
        let to = &rest[..close];
        let emoji = &rest[close + 1..];
        (to, emoji)
    } else {
        let open = line1.find("@[")?;
        if !line1.ends_with(']') {
            return None;
        }
        let emoji = &line1[..open];
        let to = &line1[open + 2..line1.len() - 1];
        if to.contains(']') {
            return None;
        }
        (to, emoji)
    };
    let to_chars = to.chars().count();
    let emoji_chars = emoji.chars().count();
    if !(1..=32).contains(&to_chars) || !(1..=32).contains(&emoji_chars) {
        return None;
    }
    if !looks_like_emoji(emoji) {
        return None;
    }
    let target = from_crockford(line2)?;
    Some(TextReaction {
        emoji: emoji.to_string(),
        to: to.to_string(),
        target: target.to_vec(),
    })
}

pub fn direct_reaction_text(emoji: &str, target: &[u8]) -> String {
    format!("{emoji}\n{}", crockford(target))
}

pub fn parse_direct_reaction(text: &str) -> Option<DirectReaction> {
    let (emoji, hash) = text.split_once('\n')?;
    if hash.contains('\n') || !is_crockford_hash_str(hash) {
        return None;
    }
    if emoji.chars().count() > 32 {
        return None;
    }
    if !emoji.is_empty() && !looks_like_emoji(emoji) {
        return None;
    }
    let target = from_crockford(hash)?;
    Some(DirectReaction {
        emoji: emoji.to_string(),
        target: target.to_vec(),
    })
}

/// One emoji grapheme and nothing else (MeshCore One's test).
pub fn looks_like_emoji(text: &str) -> bool {
    let mut graphemes = text.graphemes(true);
    let Some(first) = graphemes.next() else {
        return false;
    };
    if graphemes.next().is_some() {
        return false;
    }
    let mut chars = first.chars();
    let Some(first_cp) = chars.next().map(|c| c as u32) else {
        return false;
    };
    first_cp >= 0x2000 || first.chars().any(|c| matches!(c as u32, 0xfe0f | 0x20e3))
}
