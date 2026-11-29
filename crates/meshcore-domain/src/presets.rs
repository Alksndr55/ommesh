//! Canonical MeshCore LoRa presets and bandwidth values matched 1-to-1 with `apps/web/src/components/RadioPages.tsx`.

use serde::{Deserialize, Serialize};

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RadioPreset {
    pub id: &'static str,
    pub name_en: &'static str,
    pub name_ru: &'static str,
    pub frequency_khz: u32,
    pub bandwidth_hz: u32,
    pub spreading_factor: u8,
    pub coding_rate: u8,
}

/// All canonical presets from `apps/web/src/components/RadioPages.tsx`.
pub const RADIO_PRESETS: &[RadioPreset] = &[
    RadioPreset {
        id: "eu-uk",
        name_en: "EU/UK",
        name_ru: "EU/UK",
        frequency_khz: 869_525,
        bandwidth_hz: 250_000,
        spreading_factor: 11,
        coding_rate: 5,
    },
    RadioPreset {
        id: "eu-narrow",
        name_en: "EU narrow",
        name_ru: "EU узкий",
        frequency_khz: 869_618,
        bandwidth_hz: 62_500,
        spreading_factor: 8,
        coding_rate: 8,
    },
    RadioPreset {
        id: "us",
        name_en: "US",
        name_ru: "US",
        frequency_khz: 910_525,
        bandwidth_hz: 62_500,
        spreading_factor: 7,
        coding_rate: 5,
    },
    RadioPreset {
        id: "anz",
        name_en: "ANZ",
        name_ru: "ANZ",
        frequency_khz: 915_800,
        bandwidth_hz: 250_000,
        spreading_factor: 10,
        coding_rate: 5,
    },
    RadioPreset {
        id: "oms",
        name_en: "OMS",
        name_ru: "OMS",
        frequency_khz: 868_731,
        bandwidth_hz: 62_500,
        spreading_factor: 7,
        coding_rate: 7,
    },
];

/// Supported LoRa bandwidths in Hz (`7.8` kHz .. `500` kHz).
pub const BANDWIDTHS_HZ: &[u32] = &[
    7_800, 10_400, 15_600, 20_800, 31_250, 41_700, 62_500, 125_000, 250_000, 500_000,
];

/// Finds the canonical preset matching exact LoRa radio settings.
pub fn match_preset(
    frequency_khz: u32,
    bandwidth_hz: u32,
    spreading_factor: u8,
    coding_rate: u8,
) -> Option<&'static RadioPreset> {
    RADIO_PRESETS.iter().find(|p| {
        p.frequency_khz == frequency_khz
            && p.bandwidth_hz == bandwidth_hz
            && p.spreading_factor == spreading_factor
            && p.coding_rate == coding_rate
    })
}

/// Returns the preset label when matched, or `"869.525 · SF11"` otherwise.
pub fn preset_label(
    frequency_khz: u32,
    bandwidth_hz: u32,
    spreading_factor: u8,
    coding_rate: u8,
    ru: bool,
) -> String {
    if let Some(p) = match_preset(frequency_khz, bandwidth_hz, spreading_factor, coding_rate) {
        if ru { p.name_ru } else { p.name_en }.to_string()
    } else {
        format!(
            "{:.3} · SF{spreading_factor}",
            frequency_khz as f64 / 1000.0
        )
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn matches_eu_narrow_and_oms() {
        assert_eq!(
            match_preset(869_618, 62_500, 8, 8).map(|p| p.id),
            Some("eu-narrow")
        );
        assert_eq!(
            match_preset(868_731, 62_500, 7, 7).map(|p| p.id),
            Some("oms")
        );
        assert_eq!(
            preset_label(869_618, 62_500, 8, 8, true),
            "EU узкий"
        );
        assert_eq!(
            preset_label(869_525, 125_000, 9, 5, false),
            "869.525 · SF9"
        );
    }
}
