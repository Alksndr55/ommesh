//! Shared geographic place parsing and formatting matched 1-to-1 with `apps/web/src/lib/place.ts`.
//!
//! Handles Ommesh/RFC 5870 `geo:lat,lon;u=...`, MeshCore Open `m:lat,lon|label|poi`,
//! MeshCore-Solo `[WAY]lat,lon` / `[LOC]lat,lon`, pasted coordinates, and map URLs
//! (Yandex, Google, Apple, OpenStreetMap).

use serde::{Deserialize, Serialize};

use crate::format::utf16_to_byte;

/// The radius a rough place is sent with (metres).
pub const ROUGH_M: f64 = 1000.0;

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Place {
    pub lat: f64,
    pub lon: f64,
    /// Metres either way the real spot may be; `None` when not specified and exact.
    pub u: Option<f64>,
    /// Drawn as a circle with no pin: rounded or <= 2 decimals.
    pub rough: bool,
    /// Embedded label (e.g. MeshCore Open's `m:lat,lon|label|poi`).
    pub label: String,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct FoundPlace {
    /// Start index in UTF-16 code units.
    pub start: usize,
    /// End index in UTF-16 code units.
    pub end: usize,
    pub place: Place,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PlaceMessage {
    pub place: Place,
    pub caption: String,
}

#[derive(Clone, Copy, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct LatLon {
    pub lat: f64,
    pub lon: f64,
}

fn on_globe(lat: f64, lon: f64) -> Option<LatLon> {
    if lat.is_finite() && lon.is_finite() && lat.abs() <= 90.0 && lon.abs() <= 180.0 {
        Some(LatLon { lat, lon })
    } else {
        None
    }
}

fn decimals(number: &str) -> usize {
    match number.find('.') {
        Some(dot) => number.len() - dot - 1,
        None => 0,
    }
}

fn word_at(t: &[char], at: usize, word: &str) -> bool {
    let mut k = at;
    for w in word.chars() {
        match t.get(k) {
            Some(c) if c.eq_ignore_ascii_case(&w) => k += 1,
            _ => return false,
        }
    }
    true
}

fn parse_coord_chars(t: &[char], at: usize) -> Option<(usize, String)> {
    let mut k = at;
    if t.get(k) == Some(&'-') {
        k += 1;
    }
    let digits = t[k.min(t.len())..]
        .iter()
        .take(3)
        .take_while(|c| c.is_ascii_digit())
        .count();
    if digits == 0 {
        return None;
    }
    k += digits;
    if t.get(k) == Some(&'.') && t.get(k + 1).is_some_and(char::is_ascii_digit) {
        k += 1;
        while t.get(k).is_some_and(char::is_ascii_digit) {
            k += 1;
        }
    }
    Some((k, t[at..k].iter().collect()))
}

fn whole(t: &[char], at: usize) -> bool {
    let next = t.get(at);
    !(next.is_some_and(char::is_ascii_digit)
        || next == Some(&'…')
        || (next == Some(&'.')
            && t.get(at + 1)
                .is_some_and(|c| c.is_ascii_digit() || *c == '.')))
}

fn build_place(lat_text: &str, lon_text: &str, params: &str, label: String) -> Option<Place> {
    let lat: f64 = lat_text.parse().ok()?;
    let lon: f64 = lon_text.parse().ok()?;
    on_globe(lat, lon)?;
    let mut u: Option<f64> = None;
    for param in params.split(';') {
        if let Some((key, value)) = param.split_once('=') {
            if key.eq_ignore_ascii_case("u") {
                if let Ok(v) = value.parse::<f64>() {
                    if v.is_finite() && v >= 0.0 {
                        u = Some(v);
                    }
                }
            }
        }
    }
    let fewest = decimals(lat_text).min(decimals(lon_text));
    let cell = if fewest == 0 {
        Some(100_000.0)
    } else if fewest == 1 {
        Some(10_000.0)
    } else if fewest == 2 {
        Some(ROUGH_M)
    } else {
        None
    };
    if u.is_none() {
        u = cell;
    }
    let rough = u.is_some_and(|val| val >= 500.0);
    Some(Place {
        lat,
        lon,
        u,
        rough,
        label,
    })
}

fn match_place_at(t: &[char], at: usize) -> Option<(usize, Place)> {
    if word_at(t, at, "geo:") {
        let (k1, lat_s) = parse_coord_chars(t, at + 4)?;
        if t.get(k1) != Some(&',') {
            return None;
        }
        let (mut k, lon_s) = parse_coord_chars(t, k1 + 1)?;
        if !whole(t, k) {
            return None;
        }
        let params_start = k;
        while t.get(k) == Some(&';') {
            let key = t[k + 1..]
                .iter()
                .take_while(|c| c.is_ascii_alphabetic() || **c == '-')
                .count();
            if key == 0 || t.get(k + 1 + key) != Some(&'=') {
                break;
            }
            k += 2 + key;
            while t.get(k).is_some_and(|c| *c != ';' && !c.is_whitespace()) {
                k += 1;
            }
        }
        let params: String = t[params_start..k].iter().collect();
        let place = build_place(&lat_s, &lon_s, &params, String::new())?;
        return Some((k, place));
    }

    let is_word = |c: &char| c.is_ascii_alphanumeric() || *c == '_';
    if word_at(t, at, "m:") && !at.checked_sub(1).is_some_and(|k| is_word(&t[k])) {
        let (k1, lat_s) = parse_coord_chars(t, at + 2)?;
        if t.get(k1) != Some(&',') {
            return None;
        }
        let (k2, lon_s) = parse_coord_chars(t, k1 + 1)?;
        if t.get(k2) != Some(&'|') {
            return None;
        }
        let stop = (k2 + 1..t.len()).find(|&j| t[j] == '|' || t[j] == '\n')?;
        if t[stop] != '|' {
            return None;
        }
        let kind = t[stop + 1..]
            .iter()
            .take_while(|c| c.is_ascii_alphabetic())
            .count();
        if kind == 0 {
            return None;
        }
        let label: String = t[k2 + 1..stop].iter().collect();
        let place = build_place(&lat_s, &lon_s, "", label.trim().to_string())?;
        return Some((stop + 1 + kind, place));
    }

    if word_at(t, at, "[WAY]") || word_at(t, at, "[LOC]") {
        let (k1, lat_s) = parse_coord_chars(t, at + 5)?;
        if t.get(k1) != Some(&',') {
            return None;
        }
        let (k2, lon_s) = parse_coord_chars(t, k1 + 1)?;
        if !whole(t, k2) {
            return None;
        }
        let place = build_place(&lat_s, &lon_s, "", String::new())?;
        return Some((k2, place));
    }

    None
}

/// Parses a single place mark string (`geo:...`, `m:...`, `[WAY]...`, `[LOC]...`).
pub fn place_of_mark(mark: &str) -> Option<Place> {
    let chars: Vec<char> = mark.chars().collect();
    let (end, place) = match_place_at(&chars, 0)?;
    (end == chars.len()).then_some(place)
}

/// Finds every place mark in `text` in order, with UTF-16 `start` and `end` offsets.
pub fn find_places_utf16(text: &str) -> Vec<FoundPlace> {
    let chars: Vec<char> = text.chars().collect();
    let mut u16_off = Vec::with_capacity(chars.len() + 1);
    let mut acc = 0usize;
    u16_off.push(0);
    for &c in &chars {
        acc += c.len_utf16();
        u16_off.push(acc);
    }

    let mut out = Vec::new();
    let mut i = 0;
    while i < chars.len() {
        if let Some((end, place)) = match_place_at(&chars, i) {
            out.push(FoundPlace {
                start: u16_off[i],
                end: u16_off[end],
                place,
            });
            i = end;
        } else {
            i += 1;
        }
    }
    out
}

/// A message that carries exactly one place (at or after UTF-16 offset `from`), plus its caption.
pub fn place_message(text: &str, from_utf16: usize) -> Option<PlaceMessage> {
    let found: Vec<FoundPlace> = find_places_utf16(text)
        .into_iter()
        .filter(|f| f.start >= from_utf16)
        .collect();
    if found.len() != 1 {
        return None;
    }
    let only = found.into_iter().next()?;
    let start_b = utf16_to_byte(text, only.start);
    let end_b = utf16_to_byte(text, only.end);
    let before = text[..start_b].trim_end();
    let after = text[end_b..].trim_start();
    let caption = if !before.is_empty() && !after.is_empty() {
        format!("{before} {after}")
    } else if !before.is_empty() {
        before.to_string()
    } else {
        after.to_string()
    };
    Some(PlaceMessage {
        place: only.place,
        caption,
    })
}

/// Replaces place marks in `text` with readable text (`📍 label · caption` or `📍 <fallback>`).
pub fn text_with_places(text: &str, fallback_label: &str) -> String {
    let found = find_places_utf16(text);
    if found.is_empty() {
        return text.to_string();
    }
    if let Some(whole) = place_message(text, 0) {
        let mut parts = Vec::new();
        if !whole.place.label.is_empty() {
            parts.push(whole.place.label.as_str());
        }
        if !whole.caption.is_empty() {
            parts.push(whole.caption.as_str());
        }
        let body = if parts.is_empty() {
            fallback_label.to_string()
        } else {
            parts.join(" · ")
        };
        return format!("📍 {body}");
    }
    let mut out = String::new();
    let mut at_b = 0usize;
    for f in found {
        let start_b = utf16_to_byte(text, f.start);
        let end_b = utf16_to_byte(text, f.end);
        out.push_str(&text[at_b..start_b]);
        let label = if f.place.label.is_empty() {
            fallback_label
        } else {
            &f.place.label
        };
        out.push_str("📍 ");
        out.push_str(label);
        at_b = end_b;
    }
    out.push_str(&text[at_b..]);
    // Collapse runs of 2+ ASCII spaces into one, then trim (matching `.replace(/ {2,}/g, " ").trim()`).
    let mut collapsed = String::with_capacity(out.len());
    let mut prev_space = false;
    for c in out.chars() {
        if c == ' ' {
            if !prev_space {
                collapsed.push(' ');
            }
            prev_space = true;
        } else {
            collapsed.push(c);
            prev_space = false;
        }
    }
    collapsed.trim().to_string()
}

/// A place sent rough: rounded to the 0.01° grid.
pub fn rough_point(lat: f64, lon: f64) -> LatLon {
    LatLon {
        lat: (lat * 100.0).round() / 100.0,
        lon: (lon * 100.0).round() / 100.0,
    }
}

/// The `geo:` text that carries a place: exact with optional `;u=`, or rough rounded to 0.01°.
pub fn place_text(lat: f64, lon: f64, rough: bool, accuracy: Option<f64>) -> String {
    if rough {
        return format!("geo:{lat:.2},{lon:.2};u={}", ROUGH_M as u32);
    }
    match accuracy {
        Some(a) if a.is_finite() && a > 0.0 => {
            let u = (a.round() as i64).max(1);
            format!("geo:{lat:.5},{lon:.5};u={u}")
        }
        _ => format!("geo:{lat:.5},{lon:.5}"),
    }
}

/// Parses a plain `"lat, lon"` / `"lat lon"` / `"lat; lon"` pair (matches `geo.ts` `parseLatLon`).
pub fn parse_lat_lon(text: &str) -> Option<LatLon> {
    let trimmed = text.trim();
    if trimmed.is_empty() {
        return None;
    }
    let parts: Vec<&str> = trimmed
        .split(|c: char| c == ',' || c == ';' || c.is_whitespace())
        .filter(|s| !s.is_empty())
        .collect();
    if parts.len() != 2 {
        return None;
    }
    let lat: f64 = parts[0].parse().ok()?;
    let lon: f64 = parts[1].parse().ok()?;
    on_globe(lat, lon)
}

fn parse_float_prefix(s: &str) -> Option<(f64, usize)> {
    let bytes = s.as_bytes();
    let mut i = 0;
    if bytes.get(i) == Some(&b'-') {
        i += 1;
    }
    let start_digits = i;
    while bytes.get(i).is_some_and(u8::is_ascii_digit) {
        i += 1;
    }
    if i == start_digits {
        return None;
    }
    if bytes.get(i) == Some(&b'.') && bytes.get(i + 1).is_some_and(u8::is_ascii_digit) {
        i += 1;
        while bytes.get(i).is_some_and(u8::is_ascii_digit) {
            i += 1;
        }
    }
    let val: f64 = s[..i].parse().ok()?;
    Some((val, i))
}

fn parse_pair_sep(s: &str, allow_space_plus: bool) -> Option<(f64, f64)> {
    let (a, used_a) = parse_float_prefix(s)?;
    let mut rest = &s[used_a..];
    if let Some(r) = rest.strip_prefix(',') {
        rest = r;
    } else if rest.len() >= 3 && rest[..3].eq_ignore_ascii_case("%2C") {
        rest = &rest[3..];
    } else {
        return None;
    }
    if allow_space_plus {
        rest = rest.trim_start();
        if let Some(r) = rest.strip_prefix('+') {
            rest = r;
        } else if rest.len() >= 3 && rest[..3].eq_ignore_ascii_case("%20") {
            rest = &rest[3..];
        }
    }
    let (b, _) = parse_float_prefix(rest)?;
    Some((a, b))
}

fn find_query_param<'a>(text: &'a str, names: &[&str]) -> Option<&'a str> {
    let bytes = text.as_bytes();
    for (idx, &b) in bytes.iter().enumerate() {
        if b == b'?' || b == b'&' {
            let after = &text[idx + 1..];
            for &name in names {
                if after.len() > name.len()
                    && after[..name.len()].eq_ignore_ascii_case(name)
                    && after.as_bytes()[name.len()] == b'='
                {
                    return Some(&after[name.len() + 1..]);
                }
            }
        }
    }
    None
}

/// Parses a spot pasted or typed: any place mark, Yandex/Google/Apple/OSM URL, or decimal coordinates
/// (including comma-decimal `"55,7558 37,6173"`).
pub fn point_from_text(text: &str) -> Option<LatLon> {
    let t = text.trim();
    if t.is_empty() {
        return None;
    }
    if let Some(first) = find_places_utf16(t).into_iter().next() {
        return Some(LatLon {
            lat: first.place.lat,
            lon: first.place.lon,
        });
    }
    let lower = t.to_ascii_lowercase();
    // Yandex puts longitude first in ll= and pt=.
    if lower.contains("yandex.") {
        if let Some(val) = find_query_param(t, &["ll", "pt"]) {
            if let Some((lon, lat)) = parse_pair_sep(val, false) {
                if let Some(pt) = on_globe(lat, lon) {
                    return Some(pt);
                }
            }
        }
    }
    // OSM `#map=zoom/lat/lon`
    if let Some(pos) = t.find("#map=") {
        let after = &t[pos + 5..];
        if let Some((_, z_len)) = parse_float_prefix(after) {
            if let Some(rest) = after[z_len..].strip_prefix('/') {
                if let Some((lat, lat_len)) = parse_float_prefix(rest) {
                    if let Some(rest2) = rest[lat_len..].strip_prefix('/') {
                        if let Some((lon, _)) = parse_float_prefix(rest2) {
                            if let Some(pt) = on_globe(lat, lon) {
                                return Some(pt);
                            }
                        }
                    }
                }
            }
        }
    }
    // OSM `?mlat=...&mlon=...`
    if let Some(lat_s) = find_query_param(t, &["mlat"]) {
        if let Some((lat, used)) = parse_float_prefix(lat_s) {
            if let Some(rest) = lat_s[used..].strip_prefix("&mlon=") {
                if let Some((lon, _)) = parse_float_prefix(rest) {
                    if let Some(pt) = on_globe(lat, lon) {
                        return Some(pt);
                    }
                }
            }
        }
    }
    // Google Maps `@lat,lon`
    for (idx, _) in t.match_indices('@') {
        if let Some((lat, lon)) = parse_pair_sep(&t[idx + 1..], false) {
            if let Some(pt) = on_globe(lat, lon) {
                return Some(pt);
            }
        }
    }
    // Generic query parameters: q, query, ll, daddr, destination
    if let Some(val) = find_query_param(t, &["q", "query", "ll", "daddr", "destination"]) {
        if let Some((lat, lon)) = parse_pair_sep(val, true) {
            if let Some(pt) = on_globe(lat, lon) {
                return Some(pt);
            }
        }
    }
    if let Some(plain) = parse_lat_lon(t) {
        return Some(plain);
    }
    // Comma-decimal coordinates: `"55,7558 37,6173"`, `"55,7558; 37,6173"`, `"55,7558, 37,6173"`
    parse_comma_decimal_pair(t)
}

fn parse_comma_decimal_token(s: &str) -> Option<(f64, usize)> {
    let bytes = s.as_bytes();
    let mut i = 0;
    if bytes.get(i) == Some(&b'-') {
        i += 1;
    }
    let d1 = i;
    while bytes.get(i).is_some_and(u8::is_ascii_digit) {
        i += 1;
    }
    if i == d1 || bytes.get(i) != Some(&b',') {
        return None;
    }
    i += 1;
    let d2 = i;
    while bytes.get(i).is_some_and(u8::is_ascii_digit) {
        i += 1;
    }
    if i == d2 {
        return None;
    }
    let val: f64 = s[..i].replacen(',', ".", 1).parse().ok()?;
    Some((val, i))
}

fn parse_comma_decimal_pair(t: &str) -> Option<LatLon> {
    let (lat, used) = parse_comma_decimal_token(t)?;
    let rest = &t[used..];
    // Either optional `;`/`,` followed by whitespace (at least one space), OR `,` followed by optional whitespace
    let after_sep = if let Some(after_comma) = rest.strip_prefix(',') {
        after_comma.trim_start()
    } else if let Some(after_semi) = rest.strip_prefix(';') {
        if !after_semi.starts_with(char::is_whitespace) {
            return None;
        }
        after_semi.trim_start()
    } else if rest.starts_with(char::is_whitespace) {
        rest.trim_start()
    } else {
        return None;
    };
    let (lon, used2) = parse_comma_decimal_token(after_sep)?;
    if used2 != after_sep.len() {
        return None;
    }
    on_globe(lat, lon)
}

/// OSM raster tiles are 256 px: metres a pixel covers at `lat` and tile `zoom`.
pub fn tile_metres_per_pixel(lat: f64, zoom: f64) -> f64 {
    (156_543.033_92 * (lat * std::f64::consts::PI / 180.0).cos()) / 2.0_f64.powf(zoom)
}

/// Tile zoom (2..=17) at which `metres` fit into `px` pixels.
pub fn zoom_to_fit(lat: f64, metres: f64, px: f64) -> u8 {
    let cos = (lat * std::f64::consts::PI / 180.0).cos();
    let z = ((156_543.033_92 * cos * px) / metres.max(1.0)).log2().floor();
    if !z.is_finite() {
        return 2;
    }
    z.clamp(2.0, 17.0) as u8
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_places_and_formats_text_with_places() {
        let p = place_of_mark("geo:55.75,37.62;u=1000").unwrap();
        assert_eq!(p.lat, 55.75);
        assert_eq!(p.lon, 37.62);
        assert_eq!(p.u, Some(1000.0));
        assert!(p.rough);

        assert_eq!(
            text_with_places("geo:55.04212,73.39208;u=9 Meet you here", "Place"),
            "📍 Meet you here"
        );
        assert_eq!(text_with_places("geo:55.75,37.62;u=1000", "Place"), "📍 Place");

        let yandex = point_from_text("https://yandex.ru/maps/?ll=37.6173%2C55.7558&z=12").unwrap();
        assert!((yandex.lat - 55.7558).abs() < 1e-6);
        assert!((yandex.lon - 37.6173).abs() < 1e-6);

        let comma = point_from_text("55,7558 37,6173").unwrap();
        assert!((comma.lat - 55.7558).abs() < 1e-6);
        assert!((comma.lon - 37.6173).abs() < 1e-6);
    }
}
