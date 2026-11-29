//! Regions (the firmware's "flood scope").

use sha2::{Digest, Sha256};

use crate::bytes::{from_utf8_nul, ByteWriter};

/// The longest name the firmware keeps: `char name[31]`, NUL included.
pub const REGION_NAME_MAX: usize = 30;
/// How a repeater lists floods sent without a region.
pub const UNSCOPED: &str = "*";
const ANON_REQ_REGIONS: u8 = 0x01;

/// Normalises a typed region name; `None` if invalid.
pub fn region_name(text: &str) -> Option<String> {
    let stripped = text.trim().trim_start_matches('#').to_ascii_lowercase();
    if stripped.is_empty() || stripped.len() > REGION_NAME_MAX {
        return None;
    }
    if stripped
        .bytes()
        .all(|b| b.is_ascii_lowercase() || b.is_ascii_digit() || b == b'-')
    {
        Some(stripped)
    } else {
        None
    }
}

/// A region's key: the first 16 bytes of SHA-256 of `"#"` and its name.
pub fn region_key(name: &str) -> [u8; 16] {
    let mut hasher = Sha256::new();
    if !name.starts_with('#') {
        hasher.update(b"#");
    }
    hasher.update(name.as_bytes());
    let digest = hasher.finalize();
    let mut out = [0u8; 16];
    out.copy_from_slice(&digest[..16]);
    out
}

/// Body of an anonymous request for a repeater's regions.
pub fn regions_request() -> Vec<u8> {
    let mut w = ByteWriter::new();
    w.u8(ANON_REQ_REGIONS).u8(0);
    w.into_bytes()
}

/// Parses a repeater's region list answer (after its tag).
pub fn read_region_list(data: &[u8]) -> Vec<String> {
    if data.len() <= 4 {
        return Vec::new();
    }
    let text = from_utf8_nul(&data[4..]);
    let mut names = Vec::new();
    for part in text.split(',') {
        let trimmed = part.trim();
        let name = trimmed.strip_prefix('#').unwrap_or(trimmed);
        let valid = name == UNSCOPED
            || (!name.is_empty()
                && name.len() <= REGION_NAME_MAX
                && !name.chars().any(|c| c.is_whitespace() || c == ','));
        if valid && !names.iter().any(|existing| existing == name) {
            names.push(name.to_string());
        }
    }
    names
}
