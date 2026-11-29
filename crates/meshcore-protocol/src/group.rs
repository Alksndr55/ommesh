//! Group / channel packet encryption and MAC (AES-128-ECB + HMAC-SHA256).

use aes::cipher::{BlockEncrypt, KeyInit};
use aes::{Aes128, Block};
use hmac::{Hmac, Mac};
use sha2::{Digest, Sha256};

use crate::bytes::ByteWriter;
use crate::codes::{MAX_FRAME_SIZE, MAX_TEXT_LEN, TXT_TYPE_PLAIN};

const CIPHER_KEY_SIZE: usize = 16;
const CIPHER_MAC_SIZE: usize = 2;
const HMAC_KEY_SIZE: usize = 32;

/// Longest `name: text` this client puts in a channel message (10 cipher blocks).
pub const CHANNEL_TEXT_LEN: usize = 155;

const ECHO_FRAME_HEAD: usize = 3 + 1 + 4 + 1 + 3 + 1 + CIPHER_MAC_SIZE;

/// Whether a repeater's copy of our channel message fits in a single `logRxData` frame.
pub fn relays_audible(sender_name: &str, text: &str) -> bool {
    let body_len = (sender_name.len() + 2 + text.len()).min(MAX_TEXT_LEN);
    let plain = 4 + 1 + body_len;
    ECHO_FRAME_HEAD + plain.div_ceil(16) * 16 <= MAX_FRAME_SIZE
}

fn key_length(secret: &[u8]) -> usize {
    if secret.len() >= 32 && secret[16..32].iter().any(|&b| b != 0) {
        32
    } else {
        secret.len().min(16)
    }
}

/// First byte of SHA-256 of the secret: how a packet names its channel.
pub fn channel_hash(secret: &[u8]) -> u8 {
    let mut hasher = Sha256::new();
    hasher.update(&secret[..key_length(secret)]);
    hasher.finalize()[0]
}

/// 16-byte secret derived from a public `#hashtag` channel name (`SHA-256("#name")[..16]`).
pub fn hashtag_secret(name: &str) -> [u8; 16] {
    let normalized = if name.starts_with('#') {
        name.to_string()
    } else {
        format!("#{name}")
    };
    let digest = Sha256::digest(normalized.as_bytes());
    let mut out = [0u8; 16];
    out.copy_from_slice(&digest[..16]);
    out
}

fn encrypt_blocks(key: &[u8; CIPHER_KEY_SIZE], data: &[u8]) -> Vec<u8> {
    let cipher = Aes128::new_from_slice(key).expect("16-byte AES-128 key");
    let blocks = data.len().div_ceil(16);
    let mut out = vec![0u8; blocks * 16];
    for b in 0..blocks {
        let start = b * 16;
        let end = (start + 16).min(data.len());
        let mut block = Block::default();
        block[..end - start].copy_from_slice(&data[start..end]);
        cipher.encrypt_block(&mut block);
        out[start..start + 16].copy_from_slice(&block);
    }
    out
}

fn mac_tag(key: &[u8; HMAC_KEY_SIZE], data: &[u8]) -> [u8; CIPHER_MAC_SIZE] {
    type HmacSha256 = Hmac<Sha256>;
    let mut mac = <HmacSha256 as Mac>::new_from_slice(key).expect("HMAC accepts any key length");
    mac.update(data);
    let result = mac.finalize().into_bytes();
    [result[0], result[1]]
}

/// The payload of a group packet: channel hash, 2-byte MAC, AES-128-ECB ciphertext of `plain`.
pub fn group_payload(secret: &[u8], plain: &[u8]) -> Vec<u8> {
    let mut field = [0u8; HMAC_KEY_SIZE];
    let copy = secret.len().min(HMAC_KEY_SIZE);
    field[..copy].copy_from_slice(&secret[..copy]);
    let mut aes_key = [0u8; CIPHER_KEY_SIZE];
    aes_key.copy_from_slice(&field[..CIPHER_KEY_SIZE]);

    let cipher = encrypt_blocks(&aes_key, plain);
    let tag = mac_tag(&field, &cipher);

    let mut out = Vec::with_capacity(1 + CIPHER_MAC_SIZE + cipher.len());
    out.push(channel_hash(secret));
    out.extend_from_slice(&tag);
    out.extend_from_slice(&cipher);
    out
}

/// Payload of a channel text message (`timestamp`, `TXT_TYPE_PLAIN`, `name: text`).
pub fn group_text_payload(secret: &[u8], timestamp: u32, sender_name: &str, text: &str) -> Vec<u8> {
    let prefix = format!("{sender_name}: ");
    let prefix_bytes = prefix.as_bytes();
    let body_bytes = text.as_bytes();
    let max_body = MAX_TEXT_LEN.saturating_sub(prefix_bytes.len());
    let body = &body_bytes[..body_bytes.len().min(max_body)];

    let mut w = ByteWriter::new();
    w.u32(timestamp)
        .u8(TXT_TYPE_PLAIN)
        .bytes(prefix_bytes)
        .bytes(body);
    group_payload(secret, &w.into_bytes())
}

/// Payload of a channel datagram (`data_type`, `length`, `data`).
pub fn group_data_payload(secret: &[u8], data_type: u16, data: &[u8]) -> Vec<u8> {
    let mut w = ByteWriter::new();
    w.u16(data_type).u8(data.len() as u8).bytes(data);
    group_payload(secret, &w.into_bytes())
}

/// Payload of an overheard channel message (`timestamp`, `txt_type << 2`, `text`).
pub fn heard_group_text_payload(
    secret: &[u8],
    timestamp: u32,
    txt_type: u8,
    text: &str,
) -> Vec<u8> {
    let mut w = ByteWriter::new();
    w.u32(timestamp)
        .u8(txt_type << 2)
        .bytes(text.as_bytes());
    group_payload(secret, &w.into_bytes())
}
