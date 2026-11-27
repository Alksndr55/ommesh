//! Cayenne Low Power Payload (LPP) telemetry decoder.

use serde::{Deserialize, Serialize};

use crate::bytes::{ByteReader, ProtocolError};

/// The channel the firmware reports its own battery and MCU on.
pub const LPP_CHANNEL_SELF: u8 = 1;

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(tag = "type", rename_all = "camelCase")]
pub enum LppReading {
    DigitalIn { channel: u8, value: u8 },
    DigitalOut { channel: u8, value: u8 },
    AnalogIn { channel: u8, value: f64 },
    AnalogOut { channel: u8, value: f64 },
    GenericSensor { channel: u8, value: u32 },
    Luminosity { channel: u8, lux: u16 },
    Presence { channel: u8, value: u8 },
    Temperature { channel: u8, celsius: f64 },
    Humidity { channel: u8, percent: f64 },
    Accelerometer { channel: u8, x: f64, y: f64, z: f64 },
    Barometer { channel: u8, hpa: f64 },
    Voltage { channel: u8, volts: f64 },
    Current { channel: u8, amps: f64 },
    Frequency { channel: u8, hz: u32 },
    Percentage { channel: u8, percent: u8 },
    Altitude { channel: u8, meters: i16 },
    Concentration { channel: u8, ppm: u16 },
    Power { channel: u8, watts: u16 },
    Distance { channel: u8, meters: f64 },
    Energy { channel: u8, kwh: f64 },
    Direction { channel: u8, degrees: u16 },
    UnixTime { channel: u8, seconds: u32 },
    Gyrometer { channel: u8, x: f64, y: f64, z: f64 },
    Colour { channel: u8, r: u8, g: u8, b: u8 },
    Gps { channel: u8, lat: f64, lon: f64, alt: f64 },
    Switch { channel: u8, value: u8 },
    Unknown { channel: u8, code: u8, rest: Vec<u8> },
}

fn i24_be(r: &mut ByteReader<'_>) -> Result<i32, ProtocolError> {
    let b0 = r.u8()? as i32;
    let b1 = r.u8()? as i32;
    let b2 = r.u8()? as i32;
    let mut v = (b0 << 16) | (b1 << 8) | b2;
    if v & 0x80_0000 != 0 {
        v -= 0x100_0000;
    }
    Ok(v)
}

fn i16_be(r: &mut ByteReader<'_>) -> Result<i16, ProtocolError> {
    let hi = r.u8()?;
    let lo = r.u8()?;
    Ok(i16::from_be_bytes([hi, lo]))
}

fn u16_be(r: &mut ByteReader<'_>) -> Result<u16, ProtocolError> {
    let hi = r.u8()?;
    let lo = r.u8()?;
    Ok(u16::from_be_bytes([hi, lo]))
}

fn u32_be(r: &mut ByteReader<'_>) -> Result<u32, ProtocolError> {
    let b0 = r.u8()?;
    let b1 = r.u8()?;
    let b2 = r.u8()?;
    let b3 = r.u8()?;
    Ok(u32::from_be_bytes([b0, b1, b2, b3]))
}

pub fn decode_lpp(bytes: &[u8]) -> Vec<LppReading> {
    let mut r = ByteReader::new(bytes);
    let mut out = Vec::new();
    while r.remaining() >= 2 {
        let Ok(channel) = r.u8() else { break };
        let Ok(kind) = r.u8() else { break };
        if channel == 0 && kind == 0 {
            break;
        }
        let reading = (|| -> Result<LppReading, ProtocolError> {
            Ok(match kind {
                0x00 => LppReading::DigitalIn { channel, value: r.u8()? },
                0x01 => LppReading::DigitalOut { channel, value: r.u8()? },
                0x02 => LppReading::AnalogIn { channel, value: i16_be(&mut r)? as f64 / 100.0 },
                0x03 => LppReading::AnalogOut { channel, value: i16_be(&mut r)? as f64 / 100.0 },
                0x64 => LppReading::GenericSensor { channel, value: u32_be(&mut r)? },
                0x65 => LppReading::Luminosity { channel, lux: u16_be(&mut r)? },
                0x66 => LppReading::Presence { channel, value: r.u8()? },
                0x67 => LppReading::Temperature { channel, celsius: i16_be(&mut r)? as f64 / 10.0 },
                0x68 => LppReading::Humidity { channel, percent: r.u8()? as f64 / 2.0 },
                0x71 => LppReading::Accelerometer {
                    channel,
                    x: i16_be(&mut r)? as f64 / 1000.0,
                    y: i16_be(&mut r)? as f64 / 1000.0,
                    z: i16_be(&mut r)? as f64 / 1000.0,
                },
                0x73 => LppReading::Barometer { channel, hpa: u16_be(&mut r)? as f64 / 10.0 },
                0x74 => LppReading::Voltage { channel, volts: i16_be(&mut r)? as f64 / 100.0 },
                0x75 => LppReading::Current { channel, amps: i16_be(&mut r)? as f64 / 1000.0 },
                0x76 => LppReading::Frequency { channel, hz: u32_be(&mut r)? },
                0x78 => LppReading::Percentage { channel, percent: r.u8()? },
                0x79 => LppReading::Altitude { channel, meters: i16_be(&mut r)? },
                0x7d => LppReading::Concentration { channel, ppm: u16_be(&mut r)? },
                0x80 => LppReading::Power { channel, watts: u16_be(&mut r)? },
                0x82 => LppReading::Distance { channel, meters: u32_be(&mut r)? as f64 / 1000.0 },
                0x83 => LppReading::Energy { channel, kwh: u32_be(&mut r)? as f64 / 1000.0 },
                0x84 => LppReading::Direction { channel, degrees: u16_be(&mut r)? },
                0x85 => LppReading::UnixTime { channel, seconds: u32_be(&mut r)? },
                0x86 => LppReading::Gyrometer {
                    channel,
                    x: i16_be(&mut r)? as f64 / 100.0,
                    y: i16_be(&mut r)? as f64 / 100.0,
                    z: i16_be(&mut r)? as f64 / 100.0,
                },
                0x87 => LppReading::Colour {
                    channel,
                    r: r.u8()?,
                    g: r.u8()?,
                    b: r.u8()?,
                },
                0x88 => LppReading::Gps {
                    channel,
                    lat: i24_be(&mut r)? as f64 / 10_000.0,
                    lon: i24_be(&mut r)? as f64 / 10_000.0,
                    alt: i24_be(&mut r)? as f64 / 100.0,
                },
                0x8e => LppReading::Switch { channel, value: r.u8()? },
                other => LppReading::Unknown {
                    channel,
                    code: other,
                    rest: r.rest(),
                },
            })
        })();
        match reading {
            Ok(item) => {
                let stop = matches!(item, LppReading::Unknown { .. });
                out.push(item);
                if stop {
                    return out;
                }
            }
            Err(_) => return out,
        }
    }
    out
}

pub fn lpp_type_name(code: u8) -> &'static str {
    match code {
        0x00 => "digitalIn",
        0x01 => "digitalOut",
        0x02 => "analogIn",
        0x03 => "analogOut",
        0x64 => "genericSensor",
        0x65 => "luminosity",
        0x66 => "presence",
        0x67 => "temperature",
        0x68 => "humidity",
        0x71 => "accelerometer",
        0x73 => "barometer",
        0x74 => "voltage",
        0x75 => "current",
        0x76 => "frequency",
        0x78 => "percentage",
        0x79 => "altitude",
        0x7d => "concentration",
        0x80 => "power",
        0x82 => "distance",
        0x83 => "energy",
        0x84 => "direction",
        0x85 => "unixTime",
        0x86 => "gyrometer",
        0x87 => "colour",
        0x88 => "gps",
        0x8e => "switch",
        _ => "unknown",
    }
}
