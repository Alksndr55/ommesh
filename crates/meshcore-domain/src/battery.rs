//! Battery chemistry discharge curves matched 1-to-1 with `apps/web/src/lib/format.ts`.

use serde::{Deserialize, Serialize};

#[derive(Clone, Copy, Debug, Default, Serialize, Deserialize, PartialEq, Eq, Hash)]
#[serde(rename_all = "lowercase")]
pub enum BatteryChemistry {
    #[default]
    Liion,
    Linear,
    Lifepo4,
    Naion,
    Lto1s,
    Lto2s,
    None,
}

impl BatteryChemistry {
    pub const ALL: &'static [Self] = &[
        Self::Liion,
        Self::Linear,
        Self::Lifepo4,
        Self::Naion,
        Self::Lto1s,
        Self::Lto2s,
        Self::None,
    ];

    pub fn from_code(code: &str) -> Self {
        match code.trim().to_ascii_lowercase().as_str() {
            "linear" => Self::Linear,
            "lifepo4" => Self::Lifepo4,
            "naion" => Self::Naion,
            "lto1s" => Self::Lto1s,
            "lto2s" | "lto" => Self::Lto2s,
            "none" => Self::None,
            _ => Self::Liion,
        }
    }

    pub fn code(self) -> &'static str {
        match self {
            Self::Liion => "liion",
            Self::Linear => "linear",
            Self::Lifepo4 => "lifepo4",
            Self::Naion => "naion",
            Self::Lto1s => "lto1s",
            Self::Lto2s => "lto2s",
            Self::None => "none",
        }
    }

    /// Computes battery percentage from resting voltage in millivolts using the exact
    /// lookup tables from `apps/web/src/lib/format.ts`. Returns `None` for `BatteryChemistry::None`.
    pub fn percent(self, mv: u16) -> Option<u8> {
        const LIION: [u16; 11] = [4190, 4050, 3990, 3890, 3800, 3720, 3650, 3580, 3530, 3420, 3100];
        const LIFEPO4: [u16; 11] = [3400, 3350, 3320, 3290, 3270, 3260, 3250, 3230, 3200, 3120, 3000];
        const NAION: [u16; 11] = [3950, 3830, 3670, 3530, 3380, 3220, 3020, 2780, 2510, 2200, 1800];
        const LTO1S: [u16; 11] = [2700, 2560, 2500, 2460, 2420, 2390, 2360, 2330, 2290, 2220, 1800];
        const LTO2S: [u16; 11] = [5400, 5120, 5000, 4920, 4840, 4780, 4720, 4660, 4580, 4440, 3600];

        let curve = match self {
            Self::None => return None,
            Self::Linear => {
                let raw = ((mv as i32 - 3000) * 100) / 1200;
                return Some(raw.clamp(0, 100) as u8);
            }
            Self::Liion => &LIION,
            Self::Lifepo4 => &LIFEPO4,
            Self::Naion => &NAION,
            Self::Lto1s => &LTO1S,
            Self::Lto2s => &LTO2S,
        };

        if mv >= curve[0] {
            return Some(100);
        }
        let step = 100.0 / (curve.len() - 1) as f64;
        for i in 1..curve.len() {
            let low = curve[i];
            if mv < low {
                continue;
            }
            let high = curve[i - 1];
            let frac = (mv - low) as f64 / (high - low) as f64;
            let pct = (100.0 - i as f64 * step + frac * step).round();
            return Some(pct.clamp(0.0, 100.0) as u8);
        }
        Some(0)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn battery_curves_match_web_tables() {
        assert_eq!(BatteryChemistry::Liion.percent(3720), Some(50));
        assert_eq!(BatteryChemistry::Liion.percent(4190), Some(100));
        assert_eq!(BatteryChemistry::Liion.percent(3000), Some(0));
        assert_eq!(BatteryChemistry::Linear.percent(3600), Some(50));
        assert_eq!(BatteryChemistry::Lifepo4.percent(3260), Some(50));
        assert_eq!(BatteryChemistry::Naion.percent(3220), Some(50));
        assert_eq!(BatteryChemistry::Lto1s.percent(2700), Some(100));
        assert_eq!(BatteryChemistry::Lto1s.percent(2390), Some(50));
        assert_eq!(BatteryChemistry::Lto1s.percent(1800), Some(0));
        assert_eq!(BatteryChemistry::from_code("lto1s"), BatteryChemistry::Lto1s);
        assert_eq!(BatteryChemistry::Lto1s.code(), "lto1s");
        assert_eq!(BatteryChemistry::Lto2s.percent(4780), Some(50));
        assert_eq!(BatteryChemistry::None.percent(3950), None);
    }
}
