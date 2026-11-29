//! Line-of-sight terrain profile, 1st Fresnel zone, ITU-R P.526 diffraction, LoRa link budget,
//! and Mapzen Terrarium elevation tile decoding.
//!
//! 1-to-1 Rust port of `apps/web/src/lib/los.ts` and `apps/web/src/lib/elevation.ts`.

use std::f64::consts::PI;

use serde::{Deserialize, Serialize};

/// Atmospheric refraction bends a radio wave around the Earth (~4/3 Earth radius).
pub const K_FACTOR: f64 = 4.0 / 3.0;
pub const EARTH_M: f64 = 6_371_000.0;
/// Within 250 m of either antenna the DEM measures local yard/roofs rather than path hills.
pub const NEAR_M: f64 = 250.0;
/// DEM vertical tolerance in metres.
pub const MODEL_SLACK_M: f64 = 3.0;
/// Mapzen Terrarium tile zoom level used across Web, Android, and Desktop.
pub const TERRARIUM_ZOOM: u32 = 12;
pub const TERRARIUM_TILE_SIZE: u32 = 256;

#[derive(Clone, Copy, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct LinkRadio {
    pub frequency_khz: f64,
    pub bandwidth_hz: f64,
    pub spreading_factor: u8,
    pub coding_rate: u8,
    pub tx_power_dbm: f64,
    pub antenna_gain_dbi: f64,
    pub noise_figure_db: f64,
}

impl Default for LinkRadio {
    fn default() -> Self {
        Self {
            frequency_khz: 869_525.0,
            bandwidth_hz: 250_000.0,
            spreading_factor: 11,
            coding_rate: 5,
            tx_power_dbm: 22.0,
            antenna_gain_dbi: 2.0,
            noise_figure_db: 6.0,
        }
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub enum LosVerdict {
    Clear,
    Grazed,
    Blocked,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub enum LinkQuality {
    Good,
    Fair,
    Weak,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ElevationProfile {
    pub distance_m: f64,
    pub elevations: Vec<f64>,
}

#[derive(Clone, Copy, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ProfilePoint {
    pub d: f64,
    pub ground: f64,
    pub line: f64,
    pub fresnel: f64,
    pub near: bool,
}

#[derive(Clone, Copy, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct WorstPoint {
    pub index: usize,
    pub d: f64,
    pub clearance_m: f64,
    pub ratio: f64,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct LineOfSight {
    pub points: Vec<ProfilePoint>,
    pub worst: WorstPoint,
    pub verdict: LosVerdict,
    pub terrain_db: f64,
    pub free_space_db: f64,
    pub arrives_dbm: f64,
    pub limit_dbm: f64,
    pub margin_db: f64,
    pub bulge_m: f64,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash, Serialize, Deserialize)]
pub struct TerrariumTileCoord {
    pub z: u32,
    pub x: i32,
    pub y: i32,
}

/// Semtech minimum decodable SNR by spreading factor.
pub fn snr_limit(sf: u8) -> f64 {
    match sf {
        5 => -2.5,
        6 => -5.0,
        7 => -7.5,
        8 => -10.0,
        9 => -12.5,
        10 => -15.0,
        11 => -17.5,
        12 => -20.0,
        _ => -7.5,
    }
}

pub fn snr_quality(snr: f64) -> LinkQuality {
    if snr >= 0.0 {
        LinkQuality::Good
    } else if snr >= -5.0 {
        LinkQuality::Fair
    } else {
        LinkQuality::Weak
    }
}

/// Great-circle distance in metres (Haversine).
pub fn distance_m(lat1: f64, lon1: f64, lat2: f64, lon2: f64) -> f64 {
    let r = PI / 180.0;
    let d_lat = (lat2 - lat1) * r;
    let d_lon = (lon2 - lon1) * r;
    let a = (d_lat / 2.0).sin().powi(2)
        + (lat1 * r).cos() * (lat2 * r).cos() * (d_lon / 2.0).sin().powi(2);
    2.0 * 6_371_008.8 * a.sqrt().min(1.0).asin()
}

/// Initial forward bearing in degrees `[0, 360)`.
pub fn bearing_deg(lat1: f64, lon1: f64, lat2: f64, lon2: f64) -> f64 {
    let phi1 = lat1.to_radians();
    let phi2 = lat2.to_radians();
    let d_lon = (lon2 - lon1).to_radians();
    let y = d_lon.sin() * phi2.cos();
    let x = phi1.cos() * phi2.sin() - phi1.sin() * phi2.cos() * d_lon.cos();
    (y.atan2(x).to_degrees() + 360.0) % 360.0
}

/// Computes full line-of-sight analysis from an elevation profile and antenna heights above ground.
pub fn compute_los(
    profile: &ElevationProfile,
    height_a: f64,
    height_b: f64,
    radio: LinkRadio,
) -> Option<LineOfSight> {
    let n = profile.elevations.len();
    if n < 2 {
        return None;
    }
    let total_d = profile.distance_m.max(0.0);
    let ghz = (radio.frequency_khz / 1_000_000.0).max(0.001);
    let a = profile.elevations[0] + height_a;
    let b = profile.elevations[n - 1] + height_b;

    let mut points = Vec::with_capacity(n);
    for (i, &z) in profile.elevations.iter().enumerate() {
        let t = i as f64 / (n - 1) as f64;
        let d1 = total_d * t;
        let d2 = total_d - d1;
        let bulge = (d1 * d2) / (2.0 * K_FACTOR * EARTH_M);
        let fresnel = if d1 > 0.0 && d2 > 0.0 && total_d > 0.0 {
            17.32 * (((d1 / 1000.0) * (d2 / 1000.0)) / (ghz * (total_d / 1000.0))).sqrt()
        } else {
            0.0
        };
        points.push(ProfilePoint {
            d: d1,
            ground: z + bulge,
            line: a + (b - a) * t,
            fresnel,
            near: d1 < NEAR_M || d2 < NEAR_M,
        });
    }

    let mut worst: Option<WorstPoint> = None;
    for (i, p) in points.iter().enumerate() {
        if p.near || p.fresnel == 0.0 {
            continue;
        }
        let clearance_m = p.line - p.ground;
        let ratio = (clearance_m + MODEL_SLACK_M) / p.fresnel;
        if worst.is_none_or(|w| ratio < w.ratio) {
            worst = Some(WorstPoint {
                index: i,
                d: p.d,
                clearance_m,
                ratio,
            });
        }
    }
    let worst = worst.unwrap_or(WorstPoint {
        index: n / 2,
        d: total_d / 2.0,
        clearance_m: 1_000.0,
        ratio: 100.0,
    });

    let v = -2.0_f64.sqrt() * worst.ratio;
    let terrain_db = if v > -0.78 {
        6.9 + 20.0 * (((v - 0.1).powi(2) + 1.0).sqrt() + v - 0.1).log10()
    } else {
        0.0
    };
    let free_space_db = 20.0 * (total_d.max(1.0) / 1000.0).log10()
        + 20.0 * (radio.frequency_khz / 1000.0).max(0.001).log10()
        + 32.44;
    let arrives_dbm =
        radio.tx_power_dbm + 2.0 * radio.antenna_gain_dbi - free_space_db - terrain_db;
    let limit_dbm = -174.0
        + 10.0 * radio.bandwidth_hz.max(1.0).log10()
        + radio.noise_figure_db
        + snr_limit(radio.spreading_factor);
    let verdict = if worst.ratio >= 0.6 {
        LosVerdict::Clear
    } else if worst.ratio >= 0.0 {
        LosVerdict::Grazed
    } else {
        LosVerdict::Blocked
    };
    let bulge_m = (total_d / 2.0).powi(2) / (2.0 * K_FACTOR * EARTH_M);

    Some(LineOfSight {
        points,
        worst,
        verdict,
        terrain_db,
        free_space_db,
        arrives_dbm,
        limit_dbm,
        margin_db: arrives_dbm - limit_dbm,
        bulge_m,
    })
}

/// Decodes Mapzen Terrarium RGB pixel into elevation in metres.
#[inline]
pub fn terrarium_elevation_m(r: u8, g: u8, b: u8) -> f32 {
    (r as f64 * 256.0 + g as f64 + b as f64 / 256.0 - 32768.0) as f32
}

/// Projects `(lat, lon)` to Terrarium Mercator pixel coordinates at [`TERRARIUM_ZOOM`].
pub fn terrarium_mercator_pixel(lat: f64, lon: f64) -> (f64, f64) {
    let n = ((1u64 << TERRARIUM_ZOOM) * TERRARIUM_TILE_SIZE as u64) as f64;
    let lat_clamped = lat.clamp(-85.0511, 85.0511).to_radians();
    let x = ((lon + 180.0) / 360.0) * n;
    let y = ((1.0 - (lat_clamped.tan() + 1.0 / lat_clamped.cos()).ln() / PI) / 2.0) * n;
    (x, y)
}

/// Generates `samples` evenly spaced geographic points along the straight-line path from A to B
/// (default sample count matches Web/Android: 64..160 depending on distance).
pub fn profile_sample_count(dist_m: f64) -> usize {
    ((dist_m / 250.0).ceil() as usize).clamp(32, 160)
}

/// Returns the deduplicated list of Terrarium tiles needed to sample the profile between A and B.
pub fn required_terrarium_tiles(
    lat_a: f64,
    lon_a: f64,
    lat_b: f64,
    lon_b: f64,
    samples: usize,
) -> Vec<TerrariumTileCoord> {
    let count = samples.max(2);
    let mut tiles = Vec::new();
    let max_tile = (1i32 << TERRARIUM_ZOOM) - 1;
    for i in 0..count {
        let t = i as f64 / (count - 1) as f64;
        let lat = lat_a + (lat_b - lat_a) * t;
        let lon = lon_a + (lon_b - lon_a) * t;
        let (px, py) = terrarium_mercator_pixel(lat, lon);
        for dx in [0.0, 1.0] {
            for dy in [0.0, 1.0] {
                let ix = (px.floor() as i32 + dx as i32).max(0);
                let iy = (py.floor() as i32 + dy as i32).max(0);
                let tx = (ix / TERRARIUM_TILE_SIZE as i32).clamp(0, max_tile);
                let ty = (iy / TERRARIUM_TILE_SIZE as i32).clamp(0, max_tile);
                let coord = TerrariumTileCoord {
                    z: TERRARIUM_ZOOM,
                    x: tx,
                    y: ty,
                };
                if !tiles.contains(&coord) {
                    tiles.push(coord);
                }
            }
        }
    }
    tiles
}

/// Bilinearly samples elevation along `(lat_a, lon_a) -> (lat_b, lon_b)` using a caller-supplied
/// tile elevation lookup `(tx, ty) -> &[f32; 256*256]`.
pub fn sample_profile_with<'a, F>(
    lat_a: f64,
    lon_a: f64,
    lat_b: f64,
    lon_b: f64,
    samples: usize,
    mut tile_lookup: F,
) -> ElevationProfile
where
    F: FnMut(i32, i32) -> Option<&'a [f32]>,
{
    let count = samples.max(2);
    let dist_m = distance_m(lat_a, lon_a, lat_b, lon_b);
    let ts = TERRARIUM_TILE_SIZE as i32;
    let max_tile = (1i32 << TERRARIUM_ZOOM) - 1;

    let mut read_px = |ix: i32, iy: i32| -> f64 {
        let tx = (ix.div_euclid(ts)).clamp(0, max_tile);
        let ty = (iy.div_euclid(ts)).clamp(0, max_tile);
        let lx = ix.rem_euclid(ts) as usize;
        let ly = iy.rem_euclid(ts) as usize;
        tile_lookup(tx, ty)
            .and_then(|arr| arr.get(ly * TERRARIUM_TILE_SIZE as usize + lx))
            .map(|&v| v as f64)
            .unwrap_or(0.0)
    };

    let mut elevations = Vec::with_capacity(count);
    for i in 0..count {
        let t = i as f64 / (count - 1) as f64;
        let lat = lat_a + (lat_b - lat_a) * t;
        let lon = lon_a + (lon_b - lon_a) * t;
        let (px, py) = terrarium_mercator_pixel(lat, lon);
        let x = px.floor() as i32;
        let y = py.floor() as i32;
        let fx = px - x as f64;
        let fy = py - y as f64;
        let a = read_px(x, y);
        let b = read_px(x + 1, y);
        let c = read_px(x, y + 1);
        let d = read_px(x + 1, y + 1);
        let top = a + (b - a) * fx;
        let bot = c + (d - c) * fx;
        elevations.push(top + (bot - top) * fy);
    }

    ElevationProfile {
        distance_m: dist_m,
        elevations,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn flat_short_path_is_clear_and_hill_blocks() {
        let radio = LinkRadio::default();
        let flat = ElevationProfile {
            distance_m: 3_000.0,
            elevations: vec![100.0; 21],
        };
        let clear = compute_los(&flat, 15.0, 15.0, radio).unwrap();
        assert_eq!(clear.verdict, LosVerdict::Clear);
        assert!(clear.margin_db > 20.0);

        let mut hilly = vec![100.0; 21];
        hilly[10] = 160.0;
        let blocked = compute_los(
            &ElevationProfile {
                distance_m: 3_000.0,
                elevations: hilly,
            },
            10.0,
            10.0,
            radio,
        )
        .unwrap();
        assert_eq!(blocked.verdict, LosVerdict::Blocked);
        assert!(blocked.terrain_db > 15.0);
    }

    #[test]
    fn terrarium_rgb_decoding_matches_spec() {
        // Sea level: 32768 = 128 * 256 + 0 + 0
        assert!((terrarium_elevation_m(128, 0, 0) - 0.0).abs() < 1e-4);
        // +100.5 m: 32868.5 = 128 * 256 + 100 + 128/256
        assert!((terrarium_elevation_m(128, 100, 128) - 100.5).abs() < 1e-3);
    }
}
