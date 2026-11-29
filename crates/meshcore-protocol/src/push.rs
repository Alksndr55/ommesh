//! Sensor push subscriptions (`ReqType.Subscribe` / `Unsubscribe`).

use serde::{Deserialize, Serialize};

use crate::bytes::{from_utf8_nul, ByteReader, ByteWriter, ProtocolError};
use crate::codes::{REQ_SUBSCRIBE, REQ_UNSUBSCRIBE};
use crate::lpp::{decode_lpp, LppReading};

pub const PUSH_THRESHOLD_BYTES: usize = 14;
pub const PUSH_MAX_SECS: u16 = 0xffff;

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub enum PushableType {
    Temperature,
    Humidity,
    Barometer,
    Voltage,
    Current,
    Luminosity,
    AnalogIn,
    Altitude,
    Power,
    Concentration,
    Percentage,
}

struct PushSpec {
    code: u8,
    size: usize,
    mult: f64,
}

impl PushableType {
    fn spec(self) -> PushSpec {
        match self {
            PushableType::Temperature => PushSpec { code: 103, size: 2, mult: 10.0 },
            PushableType::Humidity => PushSpec { code: 104, size: 1, mult: 2.0 },
            PushableType::Barometer => PushSpec { code: 115, size: 2, mult: 10.0 },
            PushableType::Voltage => PushSpec { code: 116, size: 2, mult: 100.0 },
            PushableType::Current => PushSpec { code: 117, size: 2, mult: 1000.0 },
            PushableType::Luminosity => PushSpec { code: 101, size: 2, mult: 1.0 },
            PushableType::AnalogIn => PushSpec { code: 2, size: 2, mult: 100.0 },
            PushableType::Altitude => PushSpec { code: 121, size: 2, mult: 1.0 },
            PushableType::Power => PushSpec { code: 128, size: 2, mult: 1.0 },
            PushableType::Concentration => PushSpec { code: 125, size: 2, mult: 1.0 },
            PushableType::Percentage => PushSpec { code: 120, size: 1, mult: 1.0 },
        }
    }

    pub fn threshold_bytes(self) -> usize {
        2 + self.spec().size
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PushThreshold {
    pub channel: u8,
    #[serde(rename = "type")]
    pub kind: PushableType,
    pub delta: f64,
}

pub fn reading_value(reading: &LppReading) -> Option<f64> {
    match *reading {
        LppReading::Temperature { celsius, .. } => Some(celsius),
        LppReading::Humidity { percent, .. } => Some(percent),
        LppReading::Barometer { hpa, .. } => Some(hpa),
        LppReading::Voltage { volts, .. } => Some(volts),
        LppReading::Current { amps, .. } => Some(amps),
        LppReading::Luminosity { lux, .. } => Some(lux as f64),
        LppReading::AnalogIn { value, .. } => Some(value),
        LppReading::Altitude { meters, .. } => Some(meters as f64),
        LppReading::Power { watts, .. } => Some(watts as f64),
        LppReading::Concentration { ppm, .. } => Some(ppm as f64),
        LppReading::Percentage { percent, .. } => Some(percent as f64),
        _ => None,
    }
}

pub fn encode_thresholds(thresholds: &[PushThreshold]) -> Result<Vec<u8>, ProtocolError> {
    let mut w = ByteWriter::new();
    let mut size = 0usize;
    for t in thresholds {
        let spec = t.kind.spec();
        size += 2 + spec.size;
        if size > PUSH_THRESHOLD_BYTES {
            return Err(ProtocolError(format!(
                "thresholds take at most {PUSH_THRESHOLD_BYTES} bytes"
            )));
        }
        let max: u32 = if spec.size == 1 { 0xff } else { 0x7fff };
        let value = (t.delta * spec.mult).round().clamp(0.0, max as f64) as u32;
        w.u8(t.channel).u8(spec.code);
        if spec.size == 1 {
            w.u8(value as u8);
        } else {
            w.u8((value >> 8) as u8).u8((value & 0xff) as u8);
        }
    }
    Ok(w.into_bytes())
}

pub fn subscribe_request(
    tag: u32,
    timeout_secs: f64,
    thresholds: &[PushThreshold],
) -> Result<Vec<u8>, ProtocolError> {
    let deltas = encode_thresholds(thresholds)?;
    if deltas.len() < 3 {
        return Err(ProtocolError(
            "a sensor needs a threshold on at least one reading".into(),
        ));
    }
    let clamped = timeout_secs.round().clamp(1.0, PUSH_MAX_SECS as f64) as u16;
    let mut w = ByteWriter::new();
    w.u8(REQ_SUBSCRIBE)
        .u32(tag)
        .u16(clamped)
        .u8(0)
        .u8(deltas.len() as u8)
        .bytes(&deltas);
    Ok(w.into_bytes())
}

pub fn unsubscribe_request() -> Vec<u8> {
    vec![REQ_UNSUBSCRIBE]
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SubscribeAnswer {
    pub secs: u16,
    pub region: Option<String>,
}

pub fn read_subscribe_answer(data: &[u8]) -> SubscribeAnswer {
    let mut r = ByteReader::new(data);
    let secs = if r.remaining() >= 2 {
        r.u16().unwrap_or(0)
    } else {
        0
    };
    if r.remaining() >= 2 {
        let _ = r.u16();
    }
    let rest = r.rest();
    let name = from_utf8_nul(&rest).trim().to_string();
    SubscribeAnswer {
        secs,
        region: if name.is_empty() { None } else { Some(name) },
    }
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PushedReadings {
    pub time: u32,
    pub readings: Vec<LppReading>,
}

pub fn read_pushed(data: &[u8]) -> Result<PushedReadings, ProtocolError> {
    let mut r = ByteReader::new(data);
    let time = r.u32()?;
    let rest = r.rest();
    Ok(PushedReadings {
        time,
        readings: decode_lpp(&rest),
    })
}
