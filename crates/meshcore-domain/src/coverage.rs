//! Community coverage data model, parser (`nw.ommesh.ru/api/coverage`), zoom level selection,
//! and honeycomb hexagon polygon geometry matched 1-to-1 with `apps/web/src/lib/coverage/`.

use std::collections::HashMap;
use std::f64::consts::PI;

use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};

pub const COVERAGE_URL: &str = "https://nw.ommesh.ru/api/coverage";
/// Minimum logical pixel width of a hexagon across its flats before stepping to a coarser level.
pub const MIN_CELL_PX: f64 = 24.0;
/// Base cell size across its flats, matching `apps/web/src/lib/coverage/tiles.ts`.
pub const CELL_M: f64 = 200.0;
/// Honeycomb grid sizes drawn from street zoom out to city/region zoom.
pub const CELL_LEVELS: [f64; 6] = [200.0, 400.0, 800.0, 1600.0, 3200.0, 6400.0];
/// Author consent phrase signed by the radio when uploading a named survey to Ommesh.
pub const AUTHOR_CONSENT: &str = "publish-named";
const M_PER_DEG: f64 = 111_320.0;
const BASE32: &[u8; 32] = b"0123456789bcdefghjkmnpqrstuvwxyz";

// WGS 84 transverse Mercator (UTM) constants matching `apps/web/src/lib/coverage/tiles.ts`.
const UTM_A: f64 = 6_378_137.0;
const UTM_F: f64 = 1.0 / 298.257_223_563;
const UTM_E2: f64 = UTM_F * (2.0 - UTM_F);
const UTM_EP2: f64 = UTM_E2 / (1.0 - UTM_E2);
const UTM_K0: f64 = 0.9996;
const UTM_FALSE_EASTING: f64 = 500_000.0;
const UTM_FALSE_NORTHING: f64 = 10_000_000.0;

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum CellTone {
    Good,
    Fair,
    Weak,
    None,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CoverageNodeStat {
    pub key: String,
    #[serde(default)]
    pub name: Option<String>,
    #[serde(default)]
    pub n: u32,
    #[serde(default)]
    pub snr: Option<f64>,
    #[serde(default)]
    pub best: Option<f64>,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CoverageSenderStat {
    pub key: String,
    #[serde(default)]
    pub name: String,
    #[serde(default)]
    pub n: u32,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CoverageCell {
    pub lat: f64,
    pub lon: f64,
    pub n: u32,
    pub ok: u32,
    pub snr: Option<f64>,
    pub best: Option<f64>,
    pub first_at: Option<u64>,
    pub last_at: Option<u64>,
    pub tone: CellTone,
    pub nodes: Vec<CoverageNodeStat>,
    pub senders: Vec<CoverageSenderStat>,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CoverageLevel {
    pub cell_m: f64,
    pub cells: Vec<CoverageCell>,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CommunityCoverage {
    pub samples: u64,
    pub days: Option<u32>,
    pub from: Option<u64>,
    pub to: Option<u64>,
    pub levels: Vec<CoverageLevel>,
}

impl CommunityCoverage {
    /// Selects the finest level whose cell spans at least [`MIN_CELL_PX`] logical pixels.
    pub fn pick_level(&self, meters_per_px: f64) -> Option<&CoverageLevel> {
        let min_m = meters_per_px * MIN_CELL_PX;
        let mut sorted: Vec<&CoverageLevel> = self.levels.iter().collect();
        sorted.sort_by(|a, b| a.cell_m.total_cmp(&b.cell_m));
        sorted
            .iter()
            .copied()
            .find(|l| l.cell_m >= min_m && !l.cells.is_empty())
            .or_else(|| sorted.last().copied())
    }
}

/// Picks the index into a slice of cell widths (sorted ascending, metres) for a map zoom and latitude.
pub fn pick_level_index(cell_ms: &[f64], map_zoom: f64, lat: f64) -> Option<usize> {
    if cell_ms.is_empty() {
        return None;
    }
    let metres_per_px = crate::place::tile_metres_per_pixel(lat, map_zoom).max(1e-6);
    let min_m = metres_per_px * MIN_CELL_PX;
    cell_ms
        .iter()
        .position(|&m| m >= min_m)
        .or(Some(cell_ms.len() - 1))
}

/// Side length of a hexagon that is `cell_m` across its flats (`apps/web/src/lib/coverage/tiles.ts`).
pub fn hex_side(cell_m: f64) -> f64 {
    cell_m / 3.0_f64.sqrt()
}

/// Returns the 6 `(lat, lon)` corners of a flat-top hexagon centred at `(lat, lon)` of width `cell_m`.
pub fn cell_polygon(lat: f64, lon: f64, cell_m: f64) -> [(f64, f64); 6] {
    let side = hex_side(cell_m) / M_PER_DEG;
    let cos_lat = lat.to_radians().cos().abs().max(0.05);
    let d_lon = side / cos_lat;
    let mut ring = [(0.0, 0.0); 6];
    for (k, slot) in ring.iter_mut().enumerate() {
        let angle = (k as f64 * PI) / 3.0;
        *slot = (lat + side * angle.sin(), lon + d_lon * angle.cos());
    }
    ring
}

/// A single cell of the UTM honeycomb lattice (`apps/web/src/lib/coverage/tiles.ts`).
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct HexCell {
    pub key: String,
    pub r: i64,
    pub c: i64,
    pub lat: f64,
    pub lon: f64,
}

/// A surveyed honeycomb tile with the strongest tone among points that fell inside it.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct HexTile {
    pub key: String,
    pub r: i64,
    pub c: i64,
    pub lat: f64,
    pub lon: f64,
    pub tone: CellTone,
}

/// Minimal input point for aggregating survey points into honeycomb tiles.
#[derive(Clone, Copy, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct TonePoint {
    pub lat: f64,
    pub lon: f64,
    pub tone: CellTone,
}

fn tone_rank(tone: CellTone) -> u8 {
    match tone {
        CellTone::None => 0,
        CellTone::Weak => 1,
        CellTone::Fair => 2,
        CellTone::Good => 3,
    }
}

fn zone_of(lon: f64) -> i32 {
    (((lon + 180.0) / 6.0).floor() as i32 + 1).clamp(1, 60)
}

fn to_plane(lat: f64, lon: f64, zone: i32) -> (f64, f64) {
    let lon0 = (zone - 1) as f64 * 6.0 - 180.0 + 3.0;
    let phi = lat * PI / 180.0;
    let d_lon = (lon - lon0) * PI / 180.0;
    let sin = phi.sin();
    let cos = phi.cos();
    let tan = phi.tan();
    let n = UTM_A / (1.0 - UTM_E2 * sin * sin).sqrt();
    let t = tan * tan;
    let c = UTM_EP2 * cos * cos;
    let ea = cos * d_lon;
    let e2_2 = UTM_E2 * UTM_E2;
    let e2_3 = e2_2 * UTM_E2;
    let m = UTM_A
        * ((1.0 - UTM_E2 / 4.0 - 3.0 * e2_2 / 64.0 - 5.0 * e2_3 / 256.0) * phi
            - (3.0 * UTM_E2 / 8.0 + 3.0 * e2_2 / 32.0 + 45.0 * e2_3 / 1024.0) * (2.0 * phi).sin()
            + (15.0 * e2_2 / 256.0 + 45.0 * e2_3 / 1024.0) * (4.0 * phi).sin()
            - (35.0 * e2_3 / 3072.0) * (6.0 * phi).sin());
    let x = UTM_K0
        * n
        * (ea
            + (1.0 - t + c) * ea.powi(3) / 6.0
            + (5.0 - 18.0 * t + t * t + 72.0 * c - 58.0 * UTM_EP2) * ea.powi(5) / 120.0)
        + UTM_FALSE_EASTING;
    let y = UTM_K0
        * (m + n
            * tan
            * (ea * ea / 2.0
                + (5.0 - t + 9.0 * c + 4.0 * c * c) * ea.powi(4) / 24.0
                + (61.0 - 58.0 * t + t * t + 600.0 * c - 330.0 * UTM_EP2) * ea.powi(6) / 720.0))
        + if lat < 0.0 { UTM_FALSE_NORTHING } else { 0.0 };
    (x, y)
}

fn from_plane(x: f64, y: f64, zone: i32, south: bool) -> (f64, f64) {
    let lon0 = ((zone - 1) as f64 * 6.0 - 180.0 + 3.0) * (PI / 180.0);
    let m = (y - if south { UTM_FALSE_NORTHING } else { 0.0 }) / UTM_K0;
    let sq = (1.0 - UTM_E2).sqrt();
    let e1 = (1.0 - sq) / (1.0 + sq);
    let e2_2 = UTM_E2 * UTM_E2;
    let e2_3 = e2_2 * UTM_E2;
    let mu = m / (UTM_A * (1.0 - UTM_E2 / 4.0 - 3.0 * e2_2 / 64.0 - 5.0 * e2_3 / 256.0));
    let phi1 = mu
        + (3.0 * e1 / 2.0 - 27.0 * e1.powi(3) / 32.0) * (2.0 * mu).sin()
        + (21.0 * e1.powi(2) / 16.0 - 55.0 * e1.powi(4) / 32.0) * (4.0 * mu).sin()
        + (151.0 * e1.powi(3) / 96.0) * (6.0 * mu).sin()
        + (1097.0 * e1.powi(4) / 512.0) * (8.0 * mu).sin();
    let sin = phi1.sin();
    let cos = phi1.cos();
    let tan = phi1.tan();
    let n1 = UTM_A / (1.0 - UTM_E2 * sin * sin).sqrt();
    let t1 = tan * tan;
    let c1 = UTM_EP2 * cos * cos;
    let r1 = (UTM_A * (1.0 - UTM_E2)) / (1.0 - UTM_E2 * sin * sin).powf(1.5);
    let d = (x - UTM_FALSE_EASTING) / (n1 * UTM_K0);
    let phi = phi1
        - (n1 * tan / r1)
            * (d * d / 2.0
                - (5.0 + 3.0 * t1 + 10.0 * c1 - 4.0 * c1 * c1 - 9.0 * UTM_EP2) * d.powi(4) / 24.0
                + (61.0 + 90.0 * t1 + 298.0 * c1 + 45.0 * t1 * t1
                    - 252.0 * UTM_EP2
                    - 3.0 * c1 * c1)
                    * d.powi(6)
                    / 720.0);
    let lon = lon0
        + (d - (1.0 + 2.0 * t1 + c1) * d.powi(3) / 6.0
            + (5.0 - 2.0 * c1 + 28.0 * t1 - 3.0 * c1 * c1 + 8.0 * UTM_EP2 + 24.0 * t1 * t1)
                * d.powi(5)
                / 120.0)
            / cos;
    (phi * 180.0 / PI, lon * 180.0 / PI)
}

/// Computes the UTM honeycomb cell containing `(lat, lon)` at cell width `size` metres.
/// Matches `apps/web/src/lib/coverage/tiles.ts#cellOf` 1-to-1.
pub fn cell_of(lat: f64, lon: f64, size: f64) -> HexCell {
    let size = if size.is_finite() && size > 0.0 {
        size
    } else {
        CELL_M
    };
    let side = hex_side(size);
    let step_x = 1.5 * side;
    let step_y = size;
    let zone = zone_of(lon);
    let (x, y) = to_plane(lat, lon, zone);
    let c0 = (x / step_x - 0.5).round() as i64;
    let mut best_r = 0i64;
    let mut best_c = c0;
    let mut best_x = 0.0f64;
    let mut best_y = 0.0f64;
    let mut best_d = f64::INFINITY;
    for c in (c0 - 1)..=(c0 + 1) {
        let cx = (c as f64 + 0.5) * step_x;
        let offset = (c.rem_euclid(2) as f64) * (step_y / 2.0);
        let r0 = ((y - offset) / step_y - 0.5).round() as i64;
        for r in (r0 - 1)..=(r0 + 1) {
            let cy = offset + (r as f64 + 0.5) * step_y;
            let d = (x - cx) * (x - cx) + (y - cy) * (y - cy);
            if d < best_d {
                best_d = d;
                best_r = r;
                best_c = c;
                best_x = cx;
                best_y = cy;
            }
        }
    }
    let (at_lat, at_lon) = from_plane(best_x, best_y, zone, lat < 0.0);
    HexCell {
        key: format!("{zone}:{best_r}:{best_c}"),
        r: best_r,
        c: best_c,
        lat: (at_lat * 1e6).round() / 1e6,
        lon: (at_lon * 1e6).round() / 1e6,
    }
}

/// Aggregates survey points into honeycomb tiles, keeping the strongest tone per cell.
/// Matches `apps/web/src/lib/coverage/tiles.ts#tilesAt` 1-to-1.
pub fn tiles_at(points: &[TonePoint], size: f64) -> Vec<HexTile> {
    let mut map: HashMap<String, usize> = HashMap::with_capacity(points.len());
    let mut out: Vec<HexTile> = Vec::with_capacity(points.len());
    for pt in points {
        let cell = cell_of(pt.lat, pt.lon, size);
        if let Some(&idx) = map.get(&cell.key) {
            if tone_rank(pt.tone) > tone_rank(out[idx].tone) {
                out[idx].tone = pt.tone;
            }
        } else {
            map.insert(cell.key.clone(), out.len());
            out.push(HexTile {
                key: cell.key,
                r: cell.r,
                c: cell.c,
                lat: cell.lat,
                lon: cell.lon,
                tone: pt.tone,
            });
        }
    }
    out
}

/// Picks the finest honeycomb level in [`CELL_LEVELS`] whose cell is >= [`MIN_CELL_PX`] logical pixels
/// wide at OSM 256-dp tile `map_zoom` and latitude `lat`.
pub fn level_at_tile_zoom(map_zoom: f64, lat: f64) -> f64 {
    let idx = pick_level_index(&CELL_LEVELS, map_zoom, lat).unwrap_or(CELL_LEVELS.len() - 1);
    CELL_LEVELS[idx]
}

/// Base32 geohash encoder matching `apps/web/src/lib/surveyFiles.ts#geohash` 1-to-1.
pub fn geohash(lat: f64, lon: f64, precision: usize) -> String {
    let mut lat_lo = -90.0;
    let mut lat_hi = 90.0;
    let mut lon_lo = -180.0;
    let mut lon_hi = 180.0;
    let mut out = String::with_capacity(precision);
    let mut bits = 0u8;
    let mut value = 0usize;
    let mut even = true;
    while out.len() < precision {
        if even {
            let mid = (lon_lo + lon_hi) / 2.0;
            value = (value << 1) | usize::from(lon >= mid);
            if lon >= mid {
                lon_lo = mid;
            } else {
                lon_hi = mid;
            }
        } else {
            let mid = (lat_lo + lat_hi) / 2.0;
            value = (value << 1) | usize::from(lat >= mid);
            if lat >= mid {
                lat_lo = mid;
            } else {
                lat_hi = mid;
            }
        }
        even = !even;
        bits += 1;
        if bits == 5 {
            out.push(BASE32[value] as char);
            bits = 0;
            value = 0;
        }
    }
    out
}

/// SHA-256 digest signed by the radio to attribute a Wardrive upload batch to its identity.
/// Matches `apps/web/src/lib/coverage/wardrive.ts#authorMessage` 1-to-1.
pub fn wardrive_author_message(sample_ids: &[String]) -> Vec<u8> {
    let mut hasher = Sha256::new();
    hasher.update(b"ommesh-wardrive\n");
    hasher.update(AUTHOR_CONSENT.as_bytes());
    for id in sample_ids {
        hasher.update(b"\n");
        hasher.update(id.as_bytes());
    }
    hasher.finalize().to_vec()
}

#[derive(Deserialize)]
struct RawCoverage {
    #[serde(default)]
    samples: u64,
    #[serde(default)]
    days: Option<u32>,
    #[serde(default)]
    from: Option<u64>,
    #[serde(default)]
    to: Option<u64>,
    #[serde(default)]
    levels: Vec<RawLevel>,
}

#[derive(Deserialize)]
struct RawLevel {
    #[serde(rename = "cellM")]
    cell_m: f64,
    #[serde(default)]
    cells: Vec<RawCell>,
}

#[derive(Deserialize)]
#[serde(untagged)]
enum RawNodeEntry {
    Tuple4(String, String, u32, Option<f64>),
    Tuple3(String, String, u32),
    Object(CoverageNodeStat),
}

impl RawNodeEntry {
    fn into_stat(self) -> CoverageNodeStat {
        match self {
            RawNodeEntry::Tuple4(key, name, n, best) => CoverageNodeStat {
                key,
                name: Some(name),
                n,
                snr: None,
                best: best.filter(|v| v.is_finite()),
            },
            RawNodeEntry::Tuple3(key, name, n) => CoverageNodeStat {
                key,
                name: Some(name),
                n,
                snr: None,
                best: None,
            },
            RawNodeEntry::Object(mut stat) => {
                stat.snr = stat.snr.filter(|v| v.is_finite());
                stat.best = stat.best.filter(|v| v.is_finite());
                stat
            }
        }
    }
}

#[derive(Deserialize)]
#[serde(untagged)]
enum RawSenderEntry {
    Tuple3(String, String, u32),
    Object(CoverageSenderStat),
    Name(String),
}

impl RawSenderEntry {
    fn into_stat(self) -> CoverageSenderStat {
        match self {
            RawSenderEntry::Tuple3(key, name, n) => CoverageSenderStat { key, name, n },
            RawSenderEntry::Object(stat) => stat,
            RawSenderEntry::Name(name) => CoverageSenderStat {
                key: String::new(),
                name,
                n: 1,
            },
        }
    }
}

#[derive(Deserialize)]
struct RawCell {
    lat: f64,
    lon: f64,
    #[serde(default)]
    n: u32,
    #[serde(default)]
    ok: u32,
    #[serde(default)]
    snr: Option<f64>,
    #[serde(default)]
    best: Option<f64>,
    #[serde(rename = "firstAt", default)]
    first_at: Option<u64>,
    #[serde(rename = "lastAt", default)]
    last_at: Option<u64>,
    #[serde(default)]
    tone: String,
    #[serde(default)]
    nodes: Vec<RawNodeEntry>,
    #[serde(default)]
    senders: Vec<RawSenderEntry>,
}

pub fn parse_coverage_json(raw: &str) -> Option<CommunityCoverage> {
    let parsed: RawCoverage = serde_json::from_str(raw).ok()?;
    let mut levels: Vec<CoverageLevel> = parsed
        .levels
        .into_iter()
        .filter(|l| l.cell_m.is_finite() && l.cell_m > 0.0)
        .map(|l| CoverageLevel {
            cell_m: l.cell_m,
            cells: l
                .cells
                .into_iter()
                .filter_map(|c| {
                    if !c.lat.is_finite()
                        || !c.lon.is_finite()
                        || c.lat.abs() > 90.0
                        || c.lon.abs() > 180.0
                    {
                        return None;
                    }
                    let tone = match c.tone.as_str() {
                        "good" => CellTone::Good,
                        "fair" => CellTone::Fair,
                        "weak" => CellTone::Weak,
                        "none" => CellTone::None,
                        _ => return None,
                    };
                    Some(CoverageCell {
                        lat: c.lat,
                        lon: c.lon,
                        n: c.n,
                        ok: c.ok,
                        snr: c.snr.filter(|v| v.is_finite()),
                        best: c.best.filter(|v| v.is_finite()),
                        first_at: c.first_at,
                        last_at: c.last_at,
                        tone,
                        nodes: c.nodes.into_iter().map(RawNodeEntry::into_stat).collect(),
                        senders: c
                            .senders
                            .into_iter()
                            .map(RawSenderEntry::into_stat)
                            .collect(),
                    })
                })
                .collect(),
        })
        .collect();
    levels.sort_by(|a, b| a.cell_m.total_cmp(&b.cell_m));
    Some(CommunityCoverage {
        samples: parsed.samples,
        days: parsed.days,
        from: parsed.from,
        to: parsed.to,
        levels,
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_rich_coverage_and_builds_hexagon() {
        let json = r#"{
            "samples": 420,
            "days": 30,
            "levels": [
                {
                    "cellM": 500,
                    "cells": [
                        {
                            "lat": 54.99,
                            "lon": 73.37,
                            "n": 8,
                            "ok": 7,
                            "snr": 4.2,
                            "best": 8.5,
                            "firstAt": 1700000000,
                            "lastAt": 1700100000,
                            "tone": "good",
                            "nodes": [{"key": "aa11", "name": "Tower", "n": 7, "snr": 4.2, "best": 8.5}],
                            "senders": ["Omsk-1"]
                        }
                    ]
                }
            ]
        }"#;
        let cov = parse_coverage_json(json).expect("valid");
        assert_eq!(cov.samples, 420);
        assert_eq!(cov.days, Some(30));
        let cell = &cov.levels[0].cells[0];
        assert_eq!(cell.best, Some(8.5));
        assert_eq!(cell.nodes.len(), 1);
        assert_eq!(cell.senders[0].name, "Omsk-1");
        let poly = cell_polygon(cell.lat, cell.lon, 500.0);
        assert_eq!(poly.len(), 6);
        assert!((poly[0].0 - cell.lat).abs() < 1e-9);
        assert!(poly[0].1 > cell.lon);
    }

    #[test]
    fn parses_live_tuple_format_and_sorts_levels() {
        let json = r#"{
            "samples": 120,
            "days": 90,
            "from": 1700000000000,
            "to": 1700500000000,
            "levels": [
                {
                    "cellM": 2000,
                    "cells": []
                },
                {
                    "cellM": 250,
                    "cells": [
                        {
                            "lat": 54.99,
                            "lon": 73.37,
                            "n": 5,
                            "ok": 4,
                            "snr": 3.5,
                            "best": 7.0,
                            "firstAt": 1700000000000,
                            "lastAt": 1700500000000,
                            "tone": "good",
                            "nodes": [["aa11bb22", "Marksa", 4, 7.0], ["cc33dd44", "PMK-3", 2, null]],
                            "senders": [["11223344", "Alice", 5]]
                        }
                    ]
                }
            ]
        }"#;
        let cov = parse_coverage_json(json).expect("valid");
        assert_eq!(cov.levels[0].cell_m, 250.0);
        assert_eq!(cov.levels[1].cell_m, 2000.0);
        let cell = &cov.levels[0].cells[0];
        assert_eq!(cell.nodes.len(), 2);
        assert_eq!(cell.nodes[0].key, "aa11bb22");
        assert_eq!(cell.nodes[0].name.as_deref(), Some("Marksa"));
        assert_eq!(cell.nodes[0].best, Some(7.0));
        assert_eq!(cell.nodes[1].best, None);
        assert_eq!(cell.senders[0].key, "11223344");
        assert_eq!(cell.senders[0].name, "Alice");
        assert_eq!(cell.senders[0].n, 5);
        assert_eq!(pick_level_index(&[250.0, 2000.0], 14.0, 55.0), Some(0));
    }

    #[test]
    fn utm_honeycomb_cell_of_and_tiles_at_match_web() {
        for (lat, lon) in [
            (55.03, 73.37),
            (57.15, 65.53),
            (-33.87, 18.42),
            (60.17, -100.5),
        ] {
            let cell = cell_of(lat, lon, CELL_M);
            let again = cell_of(cell.lat, cell.lon, CELL_M);
            assert_eq!((again.r, again.c), (cell.r, cell.c));
        }

        let here = cell_of(55.0, 73.0, CELL_M);
        let near = cell_of(55.0003, 73.0002, CELL_M);
        assert_eq!(here.key, near.key);

        let east = cell_of(
            55.0,
            73.0 + 250.0 / (M_PER_DEG * (55.0_f64.to_radians()).cos()),
            CELL_M,
        );
        assert_ne!(here.key, east.key);

        let tiles = tiles_at(
            &[
                TonePoint {
                    lat: 55.0,
                    lon: 73.0,
                    tone: CellTone::None,
                },
                TonePoint {
                    lat: 55.0002,
                    lon: 73.0002,
                    tone: CellTone::Weak,
                },
                TonePoint {
                    lat: 55.0001,
                    lon: 73.0001,
                    tone: CellTone::Good,
                },
            ],
            CELL_M,
        );
        assert_eq!(tiles.len(), 1);
        assert_eq!(tiles[0].tone, CellTone::Good);

        // At 256px tile zoom 14 (= MapLibre 512px zoom 13), 200m fits >= 24px at lat 55
        assert_eq!(level_at_tile_zoom(14.0, 55.0), 200.0);
        assert_eq!(level_at_tile_zoom(13.0, 55.0), 400.0);
    }

    #[test]
    fn geohash_and_wardrive_author_message_match_reference() {
        assert_eq!(geohash(57.64911, 10.40744, 11), "u4pruydqqvj");
        assert_eq!(geohash(55.03, 73.37, 8).len(), 8);

        let ids = vec!["1000_A1B2C3D4_0".to_string(), "2000_A1B2C3D4_1".to_string()];
        let msg = wardrive_author_message(&ids);
        assert_eq!(msg.len(), 32);
        let expected = Sha256::digest(b"ommesh-wardrive\npublish-named\n1000_A1B2C3D4_0\n2000_A1B2C3D4_1");
        assert_eq!(msg.as_slice(), expected.as_slice());
    }
}
