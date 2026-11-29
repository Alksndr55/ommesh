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
    pub senders: Vec<String>,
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
    nodes: Vec<CoverageNodeStat>,
    #[serde(default)]
    senders: Vec<String>,
}

pub fn parse_coverage_json(raw: &str) -> Option<CommunityCoverage> {
    let parsed: RawCoverage = serde_json::from_str(raw).ok()?;
    let levels: Vec<CoverageLevel> = parsed
        .levels
        .into_iter()
        .filter(|l| l.cell_m.is_finite() && l.cell_m > 0.0)
        .map(|l| CoverageLevel {
            cell_m: l.cell_m,
            cells: l
                .cells
                .into_iter()
                .filter(|c| {
                    c.lat.is_finite()
                        && c.lon.is_finite()
                        && c.lat.abs() <= 90.0
                        && c.lon.abs() <= 180.0
                })
                .map(|c| CoverageCell {
                    lat: c.lat,
                    lon: c.lon,
                    n: c.n,
                    ok: c.ok,
                    snr: c.snr.filter(|v| v.is_finite()),
                    best: c.best.filter(|v| v.is_finite()),
                    first_at: c.first_at,
                    last_at: c.last_at,
                    tone: match c.tone.as_str() {
                        "good" => CellTone::Good,
                        "fair" => CellTone::Fair,
                        "weak" => CellTone::Weak,
                        _ => CellTone::None,
                    },
                    nodes: c.nodes,
                    senders: c.senders,
                })
                .collect(),
        })
        .collect();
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
        let poly = cell_polygon(cell.lat, cell.lon, 500.0);
        assert_eq!(poly.len(), 6);
        assert!((poly[0].0 - cell.lat).abs() < 1e-9);
        assert!(poly[0].1 > cell.lon);
    }
}
