//! UniFFI bridge exposing [`meshcore_domain`] pure logic (battery curves, LoRa presets,
//! 3-level lookalikes, transliteration, message splitting, place & key parsing, LOS/Terrarium,
//! and community coverage parsing) to native mobile shells (Android/iOS) so Desktop GPUI and
//! Android share one canonical Rust implementation.

use meshcore_domain::{battery, cli, composer, coverage, format, history, los, omapp, presets, text};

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

#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct FfiReplyHead {
    pub name: Option<String>,
    pub gap: String,
    pub quote: Option<String>,
    pub body: String,
}

#[uniffi::export]
pub fn domain_decode_lookalikes(input: String) -> String {
    text::decode_lookalikes(&input)
}

#[uniffi::export]
pub fn domain_parse_reply_head(input: String) -> Option<FfiReplyHead> {
    text::parse_reply_head(&input).map(|h| FfiReplyHead {
        name: h.name,
        gap: h.gap,
        quote: h.quote,
        body: h.body,
    })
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

#[uniffi::export]
pub fn domain_decode_route_json(out_path_len: i32, out_path: String) -> Option<String> {
    meshcore_domain::routing::contact_route(out_path_len, &out_path)
        .and_then(|v| serde_json::to_string(&v).ok())
}

#[uniffi::export]
pub fn domain_encode_route_json(hashes: Vec<String>, default_hash_bytes: u32) -> Option<String> {
    meshcore_domain::routing::encode_route(&hashes, default_hash_bytes as usize)
        .and_then(|v| serde_json::to_string(&v).ok())
}

#[uniffi::export]
pub fn domain_trace_legs_json(snrs: Vec<f64>, relays: u32) -> String {
    let legs = meshcore_domain::routing::trace_legs(&snrs, relays as usize);
    serde_json::to_string(&legs).unwrap_or_else(|_| "[]".to_string())
}

// ---- Rich text formatting (`meshcore_domain::format`) ----

#[uniffi::export]
pub fn domain_format_parse_json(input: String) -> String {
    serde_json::to_string(&format::parse_format(&input)).unwrap_or_else(|_| "[]".to_string())
}

#[uniffi::export]
pub fn domain_format_plain_text(input: String) -> String {
    format::plain_text(&input)
}

#[uniffi::export]
pub fn domain_format_runs_json(input: String) -> String {
    serde_json::to_string(&format::format_runs_utf16(&input)).unwrap_or_else(|_| "[]".to_string())
}

#[uniffi::export]
pub fn domain_format_toggle_json(
    input: String,
    start_utf16: u32,
    end_utf16: u32,
    choice: String,
) -> Option<String> {
    let ch = match choice.as_str() {
        "bold" => format::FormatChoice::Bold,
        "italic" => format::FormatChoice::Italic,
        "strike" => format::FormatChoice::Strike,
        "code" => format::FormatChoice::Code,
        "spoiler" => format::FormatChoice::Spoiler,
        _ => return None,
    };
    format::toggle_format_utf16(&input, start_utf16 as usize, end_utf16 as usize, ch)
        .and_then(|res| serde_json::to_string(&res).ok())
}

// ---- Composer (`meshcore_domain::composer` + `text::pack_lookalikes_flags`) ----

#[uniffi::export]
pub fn domain_pack_lookalikes_flags(input: String, on: bool, near: bool, cursive: bool) -> String {
    text::pack_lookalikes_flags(&input, on, near, cursive)
}

#[uniffi::export]
pub fn domain_composer_airtime_ms(
    size: u32,
    spreading_factor: u8,
    bandwidth_hz: u32,
    coding_rate: u8,
) -> f64 {
    composer::airtime_ms(
        size as usize,
        composer::RadioShape {
            spreading_factor,
            bandwidth_hz,
            coding_rate,
        },
    )
}

#[uniffi::export]
pub fn domain_composer_translit(input: String) -> String {
    composer::translit(&input)
}

#[uniffi::export]
pub fn domain_composer_has_cyrillic(input: String) -> bool {
    composer::has_cyrillic(&input)
}

#[uniffi::export]
pub fn domain_composer_split_parts(input: String, budget: u32) -> Vec<String> {
    composer::split_parts(&input, budget as usize)
}

#[uniffi::export]
pub fn domain_composer_quote_of(
    input: String,
    later: Vec<String>,
    place_fallback: String,
) -> String {
    composer::quote_of(&input, &later, &place_fallback)
}

#[uniffi::export]
pub fn domain_composer_mention_query_json(input: String, caret_utf16: u32) -> Option<String> {
    composer::mention_query_utf16(&input, caret_utf16 as usize)
        .and_then(|q| serde_json::to_string(&q).ok())
}

// ---- CLI (`meshcore_domain::cli`) ----

#[uniffi::export]
pub fn domain_cli_prepare_command(draft: String) -> String {
    cli::prepare_console_command(&draft)
}

#[uniffi::export]
pub fn domain_cli_mask_sensitive(command: String) -> String {
    cli::mask_sensitive_command(&command)
}

#[uniffi::export]
pub fn domain_cli_suggest_json(
    draft: String,
    target: String,
    limit: u32,
    mcrs_json: Option<String>,
    is_rs: bool,
) -> String {
    let t = if target == "radio" {
        cli::CliTarget::Radio
    } else {
        cli::CliTarget::Node
    };
    let mcrs = mcrs_json
        .as_deref()
        .and_then(|s| serde_json::from_str::<meshcore_protocol::mcrs::McrsInfo>(s).ok());
    let ctx = if mcrs.is_some() || is_rs {
        Some(cli::CliContext { mcrs, is_rs })
    } else {
        None
    };
    let res = cli::suggest(&draft, t, limit as usize, ctx.as_ref());
    serde_json::to_string(&res).unwrap_or_else(|_| "{\"chips\":[],\"hint\":null,\"total\":0}".into())
}

// ---- Mini-Apps `.omapp` & Remote Catalog (`meshcore_domain::omapp`) ----

#[uniffi::export]
pub fn domain_omapp_sha256_hex(bytes: Vec<u8>) -> String {
    omapp::sha256_hex(&bytes)
}

#[uniffi::export]
pub fn domain_omapp_parse_catalog_json(raw: String) -> Option<String> {
    omapp::parse_remote_catalog_json(&raw).and_then(|doc| serde_json::to_string(&doc).ok())
}

#[uniffi::export]
pub fn domain_omapp_decode_json(bytes: Vec<u8>) -> Option<String> {
    omapp::decode_omapp(&bytes)
        .ok()
        .and_then(|pkg| serde_json::to_string(&pkg).ok())
}

// ---- History (`meshcore_domain::history`) ----

#[uniffi::export]
pub fn domain_history_file_name(radio_name: String, now_ms: i64, tz_offset_min: i32) -> String {
    history::history_file_name(&radio_name, now_ms, tz_offset_min)
}
