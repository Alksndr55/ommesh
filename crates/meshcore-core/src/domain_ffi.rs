//! UniFFI bridge exposing [`meshcore_domain`] pure logic (battery curves, LoRa presets,
//! 3-level lookalikes, transliteration, message splitting, place & key parsing, LOS/Terrarium,
//! and community coverage parsing) to native mobile shells (Android/iOS) so Desktop GPUI and
//! Android share one canonical Rust implementation.

use meshcore_domain::{
    battery, cli, composer, coverage, format, history, los, multipart, node_order, omapp, place,
    presets, text, tidy,
};
use serde::{Deserialize, Serialize};

#[uniffi::export]
pub fn domain_battery_percent(chemistry: String, mv: u16) -> Option<u8> {
    battery::BatteryChemistry::from_code(&chemistry).percent(mv)
}

#[uniffi::export]
pub fn domain_radio_presets_json() -> String {
    serde_json::to_string(&presets::RADIO_PRESETS).unwrap_or_else(|_| "[]".to_string())
}

#[uniffi::export]
pub fn domain_lora_bandwidths_hz() -> Vec<u32> {
    presets::BANDWIDTHS_HZ.to_vec()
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
pub fn domain_composer_split_parts_grouped(
    input: String,
    budget: u32,
    group_id: Option<u8>,
) -> Vec<String> {
    composer::split_parts_with_group(&input, budget as usize, group_id)
}

#[uniffi::export]
pub fn domain_multipart_parse_part_json(input: String) -> Option<String> {
    multipart::parse_multipart_part(&input).and_then(|p| serde_json::to_string(&p).ok())
}

#[uniffi::export]
pub fn domain_multipart_assemble_json(
    inputs_json: String,
    now_ms: i64,
    timeout_ms: i64,
) -> String {
    let inputs: Vec<multipart::MultipartInput> =
        serde_json::from_str(&inputs_json).unwrap_or_default();
    let groups = multipart::assemble_multipart(&inputs, now_ms, timeout_ms);
    serde_json::to_string(&groups).unwrap_or_else(|_| "[]".to_string())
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

// ---- Extended Place (`meshcore_domain::place`) ----

#[uniffi::export]
pub fn domain_place_of_mark_json(mark: String) -> Option<String> {
    place::place_of_mark(&mark).and_then(|p| serde_json::to_string(&p).ok())
}

#[uniffi::export]
pub fn domain_find_places_utf16_json(input: String) -> String {
    serde_json::to_string(&place::find_places_utf16(&input)).unwrap_or_else(|_| "[]".to_string())
}

#[uniffi::export]
pub fn domain_place_message_json(input: String, from_utf16: u32) -> Option<String> {
    place::place_message(&input, from_utf16 as usize).and_then(|p| serde_json::to_string(&p).ok())
}

#[uniffi::export]
pub fn domain_text_with_places(input: String, fallback_label: String) -> String {
    place::text_with_places(&input, &fallback_label)
}

#[uniffi::export]
pub fn domain_rough_point_json(lat: f64, lon: f64) -> String {
    serde_json::to_string(&place::rough_point(lat, lon))
        .unwrap_or_else(|_| "{\"lat\":0,\"lon\":0}".to_string())
}

#[uniffi::export]
pub fn domain_place_text(lat: f64, lon: f64, rough: bool, accuracy: Option<f64>) -> String {
    place::place_text(lat, lon, rough, accuracy)
}

#[uniffi::export]
pub fn domain_point_from_text_json(input: String) -> Option<String> {
    place::point_from_text(&input).and_then(|p| serde_json::to_string(&p).ok())
}

#[uniffi::export]
pub fn domain_tile_metres_per_pixel(lat: f64, zoom: f64) -> f64 {
    place::tile_metres_per_pixel(lat, zoom)
}

#[uniffi::export]
pub fn domain_zoom_to_fit(lat: f64, metres: f64, px: f64) -> u8 {
    place::zoom_to_fit(lat, metres, px)
}

// ---- Extended LOS & Geo (`meshcore_domain::los`) ----

#[uniffi::export]
pub fn domain_distance_m(lat1: f64, lon1: f64, lat2: f64, lon2: f64) -> f64 {
    los::distance_m(lat1, lon1, lat2, lon2)
}

#[uniffi::export]
pub fn domain_bearing_deg(lat1: f64, lon1: f64, lat2: f64, lon2: f64) -> f64 {
    los::bearing_deg(lat1, lon1, lat2, lon2)
}

#[uniffi::export]
pub fn domain_snr_limit(sf: u8) -> f64 {
    los::snr_limit(sf)
}

#[uniffi::export]
pub fn domain_terrarium_mercator_pixel(lat: f64, lon: f64) -> Vec<f64> {
    let (x, y) = los::terrarium_mercator_pixel(lat, lon);
    vec![x, y]
}

#[uniffi::export]
pub fn domain_terrarium_decode_argb(pixels: Vec<i32>) -> Vec<f32> {
    pixels
        .into_iter()
        .map(|c| {
            let r = ((c >> 16) & 0xFF) as u8;
            let g = ((c >> 8) & 0xFF) as u8;
            let b = (c & 0xFF) as u8;
            los::terrarium_elevation_m(r, g, b)
        })
        .collect()
}

// ---- Extended Coverage (`meshcore_domain::coverage`) ----

#[uniffi::export]
pub fn domain_coverage_pick_level_index(cell_ms: Vec<f64>, map_zoom: f64, lat: f64) -> Option<u32> {
    coverage::pick_level_index(&cell_ms, map_zoom, lat).map(|i| i as u32)
}

#[uniffi::export]
pub fn domain_coverage_cell_polygon(lat: f64, lon: f64, cell_m: f64) -> Vec<f64> {
    let ring = coverage::cell_polygon(lat, lon, cell_m);
    let mut out = Vec::with_capacity(12);
    for (rlat, rlon) in ring {
        out.push(rlat);
        out.push(rlon);
    }
    out
}

#[uniffi::export]
pub fn domain_coverage_cell_of_json(lat: f64, lon: f64, size: f64) -> String {
    serde_json::to_string(&coverage::cell_of(lat, lon, size)).unwrap_or_else(|_| "{}".to_string())
}

#[uniffi::export]
pub fn domain_coverage_tiles_at_json(points_json: String, size: f64) -> String {
    let pts: Vec<coverage::TonePoint> = serde_json::from_str(&points_json).unwrap_or_default();
    serde_json::to_string(&coverage::tiles_at(&pts, size)).unwrap_or_else(|_| "[]".to_string())
}

#[uniffi::export]
pub fn domain_coverage_level_at(map_zoom: f64, lat: f64) -> f64 {
    coverage::level_at_tile_zoom(map_zoom, lat)
}

#[uniffi::export]
pub fn domain_geohash(lat: f64, lon: f64, precision: u32) -> String {
    coverage::geohash(lat, lon, precision.clamp(1, 16) as usize)
}

#[uniffi::export]
pub fn domain_wardrive_author_message(sample_ids: Vec<String>) -> Vec<u8> {
    coverage::wardrive_author_message(&sample_ids)
}

// ---- Extended Text (`meshcore_domain::text`) ----

#[uniffi::export]
pub fn domain_extract_web_links(input: String) -> Vec<String> {
    text::extract_web_links(&input)
}

#[uniffi::export]
pub fn domain_longest_link(input: String) -> Option<String> {
    text::longest_link(&input)
}

#[uniffi::export]
pub fn domain_emoji_only_count(input: String) -> Option<u32> {
    text::emoji_only_count(&input).map(|n| n as u32)
}

#[uniffi::export]
pub fn domain_first_emoji_grapheme(name: String) -> Option<String> {
    text::first_emoji_grapheme(&name)
}

// ---- Extended Composer (`meshcore_domain::composer`) ----

#[uniffi::export]
pub fn domain_composer_header_bytes(is_channel: bool, path_bytes: u32) -> u32 {
    let kind = if is_channel {
        composer::HeaderKind::Channel
    } else {
        composer::HeaderKind::Direct
    };
    composer::header_bytes(kind, path_bytes as usize) as u32
}

#[uniffi::export]
pub fn domain_composer_path_bytes(out_path_len: i32) -> u32 {
    if out_path_len < 0 || out_path_len == 0xFF {
        0
    } else {
        composer::path_bytes(out_path_len as u8) as u32
    }
}

#[uniffi::export]
pub fn domain_composer_ceiling_of(kind: String) -> u32 {
    let k = match kind.as_str() {
        "channel" => composer::ComposerTarget::Channel,
        "room" => composer::ComposerTarget::Room,
        _ => composer::ComposerTarget::Direct,
    };
    composer::ceiling_of(k) as u32
}

#[uniffi::export]
pub fn domain_composer_block_edges(ceiling: u32) -> Vec<u32> {
    composer::block_edges(ceiling as usize)
        .into_iter()
        .map(|v| v as u32)
        .collect()
}

#[uniffi::export]
#[allow(clippy::too_many_arguments)]
pub fn domain_composer_cost_of_json(
    input: String,
    pack_on: bool,
    pack_near: bool,
    pack_cursive: bool,
    prefix: String,
    ceiling: u32,
    header: u32,
    spreading_factor: Option<u8>,
    bandwidth_hz: Option<u32>,
    coding_rate: Option<u8>,
) -> String {
    let radio = match (spreading_factor, bandwidth_hz, coding_rate) {
        (Some(sf), Some(bw), Some(cr)) if (5..=12).contains(&sf) && bw > 0 && (5..=8).contains(&cr) => {
            Some(composer::RadioShape {
                spreading_factor: sf,
                bandwidth_hz: bw,
                coding_rate: cr,
            })
        }
        _ => None,
    };
    let cost = composer::cost_of(
        &input,
        pack_on,
        pack_near,
        pack_cursive,
        &prefix,
        ceiling as usize,
        header as usize,
        radio,
    );
    serde_json::to_string(&cost).unwrap_or_else(|_| "{}".to_string())
}

// ---- Extended CLI (`meshcore_domain::cli`) ----

#[uniffi::export]
pub fn domain_cli_commands_for_json(
    target: String,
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
    serde_json::to_string(&cli::commands_for(t, ctx.as_ref())).unwrap_or_else(|_| "[]".to_string())
}

#[uniffi::export]
pub fn domain_cli_is_dangerous(command: String) -> bool {
    cli::is_dangerous_command(&command)
}

// ---- Node Filtering & Sorting (`meshcore_domain::node_order`) ----

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct OwnedNodeSortItem {
    public_key: String,
    name: String,
    kind: u8,
    flags: u8,
    last_advert: u32,
    #[serde(default)]
    last_mod: u32,
    #[serde(default)]
    last_heard_at: Option<i64>,
    lat: f64,
    lon: f64,
    out_path_len: u8,
    #[serde(default)]
    logged_in: bool,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct NodeOrderResultDto {
    indices: Vec<usize>,
    hidden_silent: usize,
}

#[uniffi::export]
#[allow(clippy::too_many_arguments)]
pub fn domain_filter_and_sort_nodes_json(
    items_json: String,
    filter: String,
    sort: String,
    favourites_first: bool,
    query: String,
    silent_days: Option<u32>,
    now_secs: u32,
    self_lat: Option<f64>,
    self_lon: Option<f64>,
) -> String {
    let owned: Vec<OwnedNodeSortItem> = serde_json::from_str(&items_json).unwrap_or_default();
    let borrowed: Vec<node_order::NodeSortItem<'_>> = owned
        .iter()
        .map(|it| node_order::NodeSortItem {
            public_key: &it.public_key,
            name: &it.name,
            kind: it.kind,
            flags: it.flags,
            last_advert: it.last_advert,
            last_mod: it.last_mod,
            last_heard_at_ms: it.last_heard_at,
            lat: it.lat,
            lon: it.lon,
            out_path_len: it.out_path_len,
            logged_in: it.logged_in,
        })
        .collect();
    let f = match filter.as_str() {
        "people" => node_order::NodeFilter::People,
        "repeaters" => node_order::NodeFilter::Repeaters,
        "rooms" => node_order::NodeFilter::Rooms,
        "sensors" => node_order::NodeFilter::Sensors,
        "favourites" => node_order::NodeFilter::Favourites,
        "yours" => node_order::NodeFilter::Yours,
        _ => node_order::NodeFilter::All,
    };
    let s = match sort.as_str() {
        "name" => node_order::NodeSort::Name,
        "nearest" => node_order::NodeSort::Nearest,
        "relays" => node_order::NodeSort::Relays,
        _ => node_order::NodeSort::Heard,
    };
    let self_pos = match (self_lat, self_lon) {
        (Some(lat), Some(lon)) => Some((lat, lon)),
        _ => None,
    };
    let (indices, hidden_silent) = node_order::filter_and_sort_nodes(
        &borrowed,
        f,
        s,
        favourites_first,
        &query,
        silent_days,
        now_secs,
        self_pos,
    );
    serde_json::to_string(&NodeOrderResultDto {
        indices,
        hidden_silent,
    })
    .unwrap_or_else(|_| "{\"indices\":[],\"hiddenSilent\":0}".to_string())
}

// ---- Contact Freshness & Clean-Up (`meshcore_domain::tidy`) ----

#[uniffi::export]
pub fn domain_contact_heard_at_ms(
    last_advert: u32,
    last_mod: u32,
    last_heard_at_ms: Option<i64>,
) -> i64 {
    tidy::contact_heard_at_ms(last_advert, last_mod, last_heard_at_ms)
}

#[uniffi::export]
pub fn domain_contact_last_word_ms(
    last_advert: u32,
    last_mod: u32,
    last_heard_at_ms: Option<i64>,
    now_ms: i64,
) -> i64 {
    tidy::contact_last_word_ms(last_advert, last_mod, last_heard_at_ms, now_ms)
}

#[uniffi::export]
pub fn domain_compute_tidy_plan_json(
    contacts_json: String,
    days: u32,
    now_ms: i64,
) -> String {
    let inputs: Vec<tidy::TidyContactInput> =
        serde_json::from_str(&contacts_json).unwrap_or_default();
    let plan = tidy::compute_tidy_plan(&inputs, days, now_ms);
    serde_json::to_string(&plan).unwrap_or_else(|_| "{\"remove\":[],\"kept\":[]}".to_string())
}

#[uniffi::export]
pub fn domain_is_memory_tight(used: u32, max: u32, contacts_full: bool) -> bool {
    tidy::is_memory_tight(used as usize, max as usize, contacts_full)
}

#[uniffi::export]
pub fn domain_should_run_auto_tidy(
    days: Option<u32>,
    last_run_at_ms: i64,
    force: bool,
    now_ms: i64,
) -> bool {
    tidy::should_run_auto_tidy(days, last_run_at_ms, force, now_ms)
}

// ---- Protocol Helpers (`meshcore_protocol`) ----

#[uniffi::export]
pub fn domain_channel_hashtag_secret_hex(name: String) -> String {
    let secret = meshcore_protocol::group::hashtag_secret(name.trim());
    meshcore_protocol::bytes::to_hex(&secret)
}

#[uniffi::export]
pub fn domain_frame_for_stream(payload: Vec<u8>) -> Option<Vec<u8>> {
    meshcore_protocol::framing::frame_for_stream(&payload).ok()
}

#[uniffi::export]
pub fn domain_region_name(text: String) -> Option<String> {
    meshcore_protocol::region::region_name(&text)
}
