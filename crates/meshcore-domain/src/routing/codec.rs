//! Route path codec, SNR leg metrics, route policy inspection, and neighbour list helpers.
//!
//! Pure sans-IO logic shared across Desktop (GPUI), Android/iOS (UniFFI), and Web/WASM.

use serde::{Deserialize, Serialize};
use std::collections::BTreeMap;

use crate::los::distance_m;

pub const NEIGHBOUR_STALE_S: f64 = 86_400.0;
const ROUND_KM: [f64; 12] = [
    1.0, 2.0, 5.0, 10.0, 20.0, 30.0, 50.0, 100.0, 150.0, 200.0, 300.0, 500.0,
];

/// Quality bucket matching `apps/web/src/lib/los.ts#quality`.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum SignalQuality {
    Good,
    Fair,
    Weak,
}

pub fn snr_quality(snr: f64) -> SignalQuality {
    if snr >= 0.0 {
        SignalQuality::Good
    } else if snr >= -5.0 {
        SignalQuality::Fair
    } else {
        SignalQuality::Weak
    }
}

/// One measured leg along a trace: SNR going out and SNR coming back (`None` if asymmetric).
#[derive(Clone, Copy, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct MeasuredLeg {
    pub out_snr: f64,
    pub back_snr: Option<f64>,
}

impl MeasuredLeg {
    pub fn worse_snr(&self) -> f64 {
        match self.back_snr {
            Some(b) => self.out_snr.min(b),
            None => self.out_snr,
        }
    }
}

/// Route display modes matching `RouteSheet.tsx`.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum RouteMode {
    Auto,
    Direct,
    Own,
    Flood,
}

/// Four ways to ping a node matching `pingWays.ts`.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum PingWay {
    Route,
    Direct,
    Flood,
    Message,
}

/// Lightweight contact projection for pure domain routing functions.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RoutingContact {
    pub public_key: String,
    pub name: String,
    pub node_type: u8,
    pub out_path_len: i32,
    pub out_path: String,
    pub path_since: Option<i64>,
    pub lat: f64,
    pub lon: f64,
    pub last_advert: u32,
}

#[derive(Clone, Debug, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RoutingPolicyEntry {
    #[serde(default)]
    pub manual: Option<String>,
    #[serde(default)]
    pub flood: bool,
    #[serde(default)]
    pub reset_after_min: Option<u32>,
}

#[derive(Clone, Debug, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RoutingPolicyConfig {
    #[serde(default)]
    pub reset_after_min: Option<u32>,
    #[serde(default)]
    pub nodes_too: bool,
    #[serde(default)]
    pub contacts: BTreeMap<String, RoutingPolicyEntry>,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct EncodedRoute {
    pub out_path_len: u8,
    pub out_path_hex: String,
}

pub fn has_valid_position(lat: f64, lon: f64) -> bool {
    lat.is_finite()
        && lon.is_finite()
        && (lat != 0.0 || lon != 0.0)
        && lat.abs() <= 90.0
        && lon.abs() <= 180.0
}

pub fn distance_km(lat1: f64, lon1: f64, lat2: f64, lon2: f64) -> f64 {
    distance_m(lat1, lon1, lat2, lon2) / 1000.0
}

pub fn is_conversation_type(node_type: u8) -> bool {
    node_type == 1 || node_type == 3
}

/// Hop count of a contact's stored route, or `None` when unknown (`0xFF` or `< 0`).
pub fn contact_hops(out_path_len: i32) -> Option<usize> {
    if out_path_len == 0xFF || out_path_len < 0 {
        None
    } else {
        Some((out_path_len & 0x3F) as usize)
    }
}

/// Hash size in bytes of a contact's stored route, falling back to radio's `pathHashMode`.
pub fn contact_hash_bytes(out_path_len: i32, default_path_hash_mode: Option<u8>) -> usize {
    if out_path_len != 0xFF && out_path_len >= 0 {
        ((((out_path_len >> 6) & 0x03) + 1) as usize).clamp(1, 4)
    } else {
        ((default_path_hash_mode.unwrap_or(0) as usize) + 1).clamp(1, 3)
    }
}

/// Decodes a contact's stored route into lowercase hex relay hashes (nearest first).
/// Returns `Some(vec![])` for a 0-hop direct route, and `None` when unknown (`0xFF`).
pub fn contact_route(out_path_len: i32, out_path: &str) -> Option<Vec<String>> {
    if out_path_len == 0xFF || out_path_len < 0 {
        return None;
    }
    let count = (out_path_len & 0x3F) as usize;
    if count == 0 {
        return Some(Vec::new());
    }
    let hex_width = (((out_path_len >> 6) & 0x03) as usize + 1) * 2;
    let chars: Vec<char> = out_path.chars().map(|c| c.to_ascii_lowercase()).collect();
    let mut out = Vec::with_capacity(count);
    for i in 0..count {
        let start = i * hex_width;
        let end = start + hex_width;
        if end <= chars.len() {
            out.push(chars[start..end].iter().collect());
        }
    }
    Some(out)
}

pub fn route_signature(out_path_len: i32, out_path: &str) -> String {
    if out_path_len == 0xFF || out_path_len < 0 {
        return "none".to_string();
    }
    let hops = (out_path_len & 0x3F) as usize;
    if hops == 0 {
        return "0:".to_string();
    }
    let hash_bytes = ((out_path_len >> 6) & 0x03) as usize + 1;
    let hex_len = hops * hash_bytes * 2;
    let prefix: String = out_path
        .chars()
        .take(hex_len)
        .map(|c| c.to_ascii_lowercase())
        .collect();
    format!("{out_path_len}:{prefix}")
}

/// Encodes a list of hex relay hashes into `(out_path_len, padded_hex_128)` for `CMD_ADD_UPDATE_CONTACT`.
/// Returns `None` if invalid (mixed widths, >63 hops, >64 bytes, or non-hex).
pub fn encode_route(hashes: &[String], default_hash_bytes: usize) -> Option<EncodedRoute> {
    let clean: Vec<String> = hashes.iter().map(|s| s.trim().to_ascii_lowercase()).collect();
    if clean.is_empty() {
        return Some(EncodedRoute {
            out_path_len: 0,
            out_path_hex: "0".repeat(128),
        });
    }
    let size_bytes = {
        let len = clean[0].len();
        if len == 0 || len % 2 != 0 {
            return None;
        }
        len / 2
    };
    let _ = default_hash_bytes;
    if !(1..=4).contains(&size_bytes) {
        return None;
    }
    if clean.len() > 63 || clean.len() * size_bytes > 64 {
        return None;
    }
    let hex_len = size_bytes * 2;
    for h in &clean {
        if h.len() != hex_len || !h.bytes().all(|b| b.is_ascii_hexdigit()) {
            return None;
        }
    }
    let out_path_len = (clean.len() | ((size_bytes - 1) << 6)) as u8;
    let mut joined = String::with_capacity(128);
    for h in &clean {
        joined.push_str(h);
    }
    while joined.len() < 128 {
        joined.push('0');
    }
    Some(EncodedRoute {
        out_path_len,
        out_path_hex: joined,
    })
}

/// Pairs outbound and return SNRs from a symmetric trace through `relays` hops.
pub fn trace_legs(snrs: &[f64], relays: usize) -> Vec<MeasuredLeg> {
    if relays == 0 || snrs.is_empty() {
        return Vec::new();
    }
    let mut out = Vec::with_capacity(relays);
    for j in 0..relays {
        let Some(&out_snr) = snrs.get(j) else {
            break;
        };
        let back_idx = 2 * relays - 1 - j;
        let Some(&back_snr) = snrs.get(back_idx) else {
            break;
        };
        out.push(MeasuredLeg {
            out_snr,
            back_snr: Some(back_snr),
        });
    }
    out
}

/// Contacts whose key starts with `hash` (excluding `exclude_key`), preferring repeaters/rooms.
pub fn candidates_of_hash<'a>(
    hash: &str,
    contacts: &'a [RoutingContact],
    exclude_key: Option<&str>,
) -> Vec<&'a RoutingContact> {
    let h = hash.to_ascii_lowercase();
    if h.is_empty() {
        return Vec::new();
    }
    let excl = exclude_key.map(|s| s.to_ascii_lowercase());
    let mut all: Vec<&'a RoutingContact> = Vec::new();
    let mut relaying: Vec<&'a RoutingContact> = Vec::new();
    for c in contacts {
        let k = c.public_key.to_ascii_lowercase();
        if k.starts_with(&h) && excl.as_deref() != Some(k.as_str()) {
            if c.node_type == 2 || c.node_type == 3 {
                relaying.push(c);
            }
            all.push(c);
        }
    }
    if !relaying.is_empty() {
        relaying
    } else {
        all
    }
}

pub fn relay_of<'a>(
    hash: &str,
    contacts: &'a [RoutingContact],
    exclude_key: Option<&str>,
) -> Option<&'a RoutingContact> {
    let found = candidates_of_hash(hash, contacts, exclude_key);
    if found.len() == 1 {
        Some(found[0])
    } else {
        None
    }
}

pub fn name_of_hash(
    hash: &str,
    contacts: &[RoutingContact],
    exclude_key: Option<&str>,
) -> Option<String> {
    let r = relay_of(hash, contacts, exclude_key)?;
    if r.name.trim().is_empty() {
        Some(r.public_key.chars().take(8).collect())
    } else {
        Some(r.name.clone())
    }
}

/// Whether a chain of hashes matches a list of contact keys or hashes.
pub fn same_relays(hashes: &[String], relays: &[String]) -> bool {
    if hashes.len() != relays.len() {
        return false;
    }
    hashes.iter().zip(relays.iter()).all(|(a, b)| {
        let al = a.to_ascii_lowercase();
        let bl = b.to_ascii_lowercase();
        al.starts_with(&bl) || bl.starts_with(&al)
    })
}

pub fn is_route_set_by_hand(contact: &RoutingContact, routing: &RoutingPolicyConfig) -> bool {
    if contact.out_path_len == 0xFF || contact.out_path_len < 0 {
        return false;
    }
    let key = contact.public_key.to_ascii_lowercase();
    let Some(manual) = routing.contacts.get(&key).and_then(|p| p.manual.as_deref()) else {
        return false;
    };
    let normalized_manual = if let Some((len_str, hex_part)) = manual.split_once(':') {
        if let Ok(len) = len_str.parse::<i32>() {
            route_signature(len, hex_part)
        } else {
            manual.to_string()
        }
    } else {
        manual.to_string()
    };
    normalized_manual == route_signature(contact.out_path_len, &contact.out_path)
}

pub fn is_flood_pinned(contact_key: &str, routing: &RoutingPolicyConfig) -> bool {
    routing
        .contacts
        .get(&contact_key.to_ascii_lowercase())
        .map(|p| p.flood)
        .unwrap_or(false)
}

pub fn effective_reset_after_min(
    contact: &RoutingContact,
    routing: &RoutingPolicyConfig,
) -> Option<u32> {
    let key = contact.public_key.to_ascii_lowercase();
    if let Some(own) = routing.contacts.get(&key).and_then(|p| p.reset_after_min) {
        return if own == 0 { None } else { Some(own) };
    }
    if routing.nodes_too || is_conversation_type(contact.node_type) {
        routing.reset_after_min.filter(|&m| m > 0)
    } else {
        None
    }
}

pub fn route_expires_at_ms(
    contact: &RoutingContact,
    routing: &RoutingPolicyConfig,
) -> Option<i64> {
    if contact.out_path_len == 0xFF || contact.out_path_len < 0 {
        return None;
    }
    let since = contact.path_since?;
    if is_flood_pinned(&contact.public_key, routing) || is_route_set_by_hand(contact, routing) {
        return None;
    }
    let limit_min = effective_reset_after_min(contact, routing)? as i64;
    Some(since + limit_min * 60_000)
}

pub fn current_route_mode(contact: &RoutingContact, routing: &RoutingPolicyConfig) -> RouteMode {
    if is_flood_pinned(&contact.public_key, routing) {
        return RouteMode::Flood;
    }
    let held = contact_route(contact.out_path_len, &contact.out_path);
    let by_hand = is_route_set_by_hand(contact, routing);
    if by_hand {
        if let Some(relays) = held {
            return if relays.is_empty() {
                RouteMode::Direct
            } else {
                RouteMode::Own
            };
        }
    }
    RouteMode::Auto
}

pub fn lost_in_a_row(ok_flags: &[bool]) -> usize {
    let mut n = 0;
    for &ok in ok_flags.iter().rev() {
        if !ok {
            n += 1;
        } else {
            break;
        }
    }
    n
}

pub fn newest_way(
    route_at: Option<i64>,
    direct_at: Option<i64>,
    flood_at: Option<i64>,
    message_at: Option<i64>,
) -> Option<PingWay> {
    let candidates = [
        (PingWay::Route, route_at),
        (PingWay::Direct, direct_at),
        (PingWay::Flood, flood_at),
        (PingWay::Message, message_at),
    ];
    let mut best: Option<PingWay> = None;
    let mut best_at = i64::MIN;
    for (w, at) in candidates {
        if let Some(ts) = at {
            if ts > best_at {
                best_at = ts;
                best = Some(w);
            }
        }
    }
    best
}

// ---- Neighbour list sorting & filtering ----

#[derive(Clone, Copy, Debug, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum NeighbourSort {
    #[default]
    Signal,
    Heard,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct NeighbourInfo {
    pub prefix_hex: String,
    pub snr: f64,
    pub heard_secs_ago: u32,
}

#[derive(Clone, Debug, Default, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct NeighbourFilter {
    #[serde(default)]
    pub min_snr: Option<f64>,
    #[serde(default)]
    pub from_km: f64,
    #[serde(default)]
    pub to_km: Option<f64>,
    #[serde(default)]
    pub recent: bool,
}

impl NeighbourFilter {
    pub fn is_active(&self) -> bool {
        self.min_snr.is_some() || self.from_km > 0.0 || self.to_km.is_some() || self.recent
    }
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct NeighbourRow {
    pub prefix: String,
    pub snr: f64,
    pub heard_s: f64,
    pub contact_key: Option<String>,
    pub contact_name: Option<String>,
    pub contact_type: Option<u8>,
    pub contact_lat: Option<f64>,
    pub contact_lon: Option<f64>,
    pub placed: bool,
    pub km: Option<f64>,
    pub stale: bool,
}

pub fn contact_of_prefix<'a>(
    contacts: &'a [RoutingContact],
    prefix: &str,
) -> Option<&'a RoutingContact> {
    if prefix.is_empty() {
        return None;
    }
    let p = prefix.to_ascii_lowercase();
    contacts
        .iter()
        .find(|c| c.public_key.to_ascii_lowercase().starts_with(&p))
}

pub fn neighbour_rows(
    contacts: &[RoutingContact],
    neighbours: &[NeighbourInfo],
    hub_key: &str,
    meta_at_ms: i64,
    now_ms: i64,
    order: NeighbourSort,
) -> Vec<NeighbourRow> {
    let k = hub_key.to_ascii_lowercase();
    let hub = contacts
        .iter()
        .find(|c| c.public_key.eq_ignore_ascii_case(&k));
    let hub_placed = hub
        .map(|h| has_valid_position(h.lat, h.lon))
        .unwrap_or(false);
    let since_s = if meta_at_ms > 0 {
        ((now_ms - meta_at_ms) as f64 / 1000.0).max(0.0)
    } else {
        0.0
    };
    let mut rows: Vec<NeighbourRow> = neighbours
        .iter()
        .map(|n| {
            let c = contact_of_prefix(contacts, &n.prefix_hex);
            let heard_s = n.heard_secs_ago as f64 + since_s;
            let placed = c.map(|x| has_valid_position(x.lat, x.lon)).unwrap_or(false);
            let km = if hub_placed && placed {
                let h = hub.unwrap();
                let x = c.unwrap();
                Some(distance_km(h.lat, h.lon, x.lat, x.lon))
            } else {
                None
            };
            NeighbourRow {
                prefix: n.prefix_hex.clone(),
                snr: n.snr,
                heard_s,
                contact_key: c.map(|x| x.public_key.to_ascii_lowercase()),
                contact_name: c.map(|x| x.name.clone()),
                contact_type: c.map(|x| x.node_type),
                contact_lat: c.map(|x| x.lat),
                contact_lon: c.map(|x| x.lon),
                placed,
                km,
                stale: heard_s > NEIGHBOUR_STALE_S,
            }
        })
        .collect();
    match order {
        NeighbourSort::Signal => {
            rows.sort_by(|a, b| {
                b.snr
                    .total_cmp(&a.snr)
                    .then_with(|| a.heard_s.total_cmp(&b.heard_s))
            });
        }
        NeighbourSort::Heard => {
            rows.sort_by(|a, b| {
                a.heard_s
                    .total_cmp(&b.heard_s)
                    .then_with(|| b.snr.total_cmp(&a.snr))
            });
        }
    }
    rows
}

pub fn within_distance(row: &NeighbourRow, filter: Option<&NeighbourFilter>) -> bool {
    let Some(f) = filter else {
        return true;
    };
    let Some(km) = row.km else {
        return true;
    };
    if km < f.from_km {
        return false;
    }
    if let Some(to_km) = f.to_km {
        if km > to_km {
            return false;
        }
    }
    true
}

pub fn passes_neighbour_filter(row: &NeighbourRow, filter: Option<&NeighbourFilter>) -> bool {
    let Some(f) = filter else {
        return true;
    };
    if let Some(min_snr) = f.min_snr {
        if row.snr < min_snr {
            return false;
        }
    }
    if f.recent && row.stale {
        return false;
    }
    within_distance(row, Some(f))
}

pub fn scale_km(rows: &[NeighbourRow]) -> f64 {
    let far = rows
        .iter()
        .filter_map(|r| r.km)
        .fold(0.0_f64, |acc, v| acc.max(v));
    for &step in &ROUND_KM {
        if step >= far {
            return step;
        }
    }
    ((far / 500.0).ceil() * 500.0).max(1.0)
}

pub fn km_to_place(km: f64, max_km: f64) -> f32 {
    if max_km <= 0.0 {
        0.0
    } else {
        (km.clamp(0.0, max_km) / max_km).sqrt() as f32
    }
}

pub fn place_to_km(place: f32, max_km: f64) -> f64 {
    let p = place as f64;
    let km = max_km * p * p;
    if km < 1.0 {
        (km * 10.0).round() / 10.0
    } else if km < 10.0 {
        (km * 2.0).round() / 2.0
    } else {
        km.round()
    }
}

pub fn format_distance_ru(km: f64) -> String {
    if km < 1.0 {
        format!("{} м", (km * 1000.0).round() as i64)
    } else if km < 10.0 {
        let rounded = (km * 10.0).round() / 10.0;
        if (rounded - rounded.round()).abs() < 1e-6 {
            format!("{} км", rounded.round() as i64)
        } else {
            format!("{:.1} км", rounded)
        }
    } else {
        format!("{} км", km.round() as i64)
    }
}
