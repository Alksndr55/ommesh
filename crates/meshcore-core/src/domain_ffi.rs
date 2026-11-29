//! UniFFI bridge exposing [`meshcore_domain`] pure logic (battery curves, LoRa presets,
//! 3-level lookalikes, transliteration, message splitting, place & key parsing, LOS/Terrarium,
//! and community coverage parsing) to native mobile shells (Android/iOS) so Desktop GPUI and
//! Android share one canonical Rust implementation.

use meshcore_domain::{battery, coverage, los, presets, text};

#[uniffi::export]
pub fn domain_battery_percent(chemistry: String, mv: u16) -> Option<u8> {
    battery::BatteryChemistry::from_code(&chemistry).percent(mv)
}

#[uniffi::export]
pub fn domain_preset_label(
    frequency_khz: u32,
    bandwidth_hz: u32,
    spreading_factor: u8,
    coding_rate: u8,
    ru: bool,
) -> String {
    presets::preset_label(frequency_khz, bandwidth_hz, spreading_factor, coding_rate, ru)
}

#[uniffi::export]
pub fn domain_pack_lookalikes(input: String, level: String) -> String {
    let lvl = match level.trim().to_ascii_lowercase().as_str() {
        "off" => text::LookalikeLevel::Off,
        "near" => text::LookalikeLevel::Near,
        "cursive" => text::LookalikeLevel::Cursive,
        _ => text::LookalikeLevel::Exact,
    };
    text::pack_lookalikes(&input, lvl)
}

#[uniffi::export]
pub fn domain_decode_lookalikes(input: String) -> String {
    text::decode_lookalikes(&input)
}

#[uniffi::export]
pub fn domain_translit_ru(input: String) -> String {
    text::translit_ru(&input)
}

#[uniffi::export]
pub fn domain_split_parts(input: String, budget: u32) -> Vec<String> {
    text::split_parts(&input, budget as usize)
}

#[uniffi::export]
pub fn domain_parse_place_json(input: String) -> Option<String> {
    text::parse_place(&input).and_then(|p| serde_json::to_string(&p).ok())
}

#[uniffi::export]
pub fn domain_parse_pasted_key_json(input: String) -> Option<String> {
    text::parse_pasted_key(&input).and_then(|k| serde_json::to_string(&k).ok())
}

#[uniffi::export]
pub fn domain_compute_los_json(
    distance_m: f64,
    elevations: Vec<f64>,
    height_a: f64,
    height_b: f64,
    radio_json: String,
) -> Option<String> {
    let radio: los::LinkRadio = serde_json::from_str(&radio_json).unwrap_or_default();
    let profile = los::ElevationProfile {
        distance_m,
        elevations,
    };
    los::compute_los(&profile, height_a, height_b, radio)
        .and_then(|res| serde_json::to_string(&res).ok())
}

#[uniffi::export]
pub fn domain_terrarium_elevation_m(r: u8, g: u8, b: u8) -> f32 {
    los::terrarium_elevation_m(r, g, b)
}

#[uniffi::export]
pub fn domain_parse_coverage_json(raw: String) -> Option<String> {
    coverage::parse_coverage_json(&raw).and_then(|c| serde_json::to_string(&c).ok())
}
