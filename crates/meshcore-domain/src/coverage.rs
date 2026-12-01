//! Community coverage data model, parser (`nw.ommesh.ru/api/coverage`), zoom level selection,
//! and honeycomb hexagon polygon geometry matched 1-to-1 with `apps/web/src/lib/coverage/`.

use std::f64::consts::PI;

use serde::{Deserialize, Serialize};

pub const COVERAGE_URL: &str = "https://nw.ommesh.ru/api/coverage";
/// Minimum logical pixel width of a hexagon across its flats before stepping to a coarser level.
pub const MIN_CELL_PX: f64 = 24.0;
const M_PER_DEG: f64 = 111_320.0;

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
}
