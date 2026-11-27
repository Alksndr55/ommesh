//! LoRa time on air and request/trace timeout budgets.

use serde::{Deserialize, Serialize};

#[derive(Clone, Copy, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct AirtimeRadio {
    pub bandwidth_hz: f64,
    pub spreading_factor: u8,
    /// Denominator of the coding rate: 5 for 4/5 up to 8 for 4/8.
    pub coding_rate: u8,
}

/// Time on air of a packet of `bytes`, ms.
pub fn lora_airtime_ms(bytes: usize, radio: AirtimeRadio) -> f64 {
    let sf = radio.spreading_factor as f64;
    let symbol_ms = (2.0_f64.powf(sf) / radio.bandwidth_hz) * 1000.0;
    let preamble = if radio.spreading_factor <= 8 {
        32.0
    } else {
        16.0
    };
    let low_rate = if symbol_ms >= 16.0 { 1.0 } else { 0.0 };
    let bits = 8.0 * (bytes as f64) - 4.0 * sf + 28.0 + 16.0;
    let payload =
        8.0 + ((bits / (4.0 * (sf - 2.0 * low_rate))).ceil() * (radio.coding_rate as f64)).max(0.0);
    (preamble + 4.25 + payload) * symbol_ms
}

/// The longest a trace through `hops` hashes of `hash_size` bytes should take to come back, ms.
pub fn trace_budget_ms(hops: usize, hash_size: usize, radio: AirtimeRadio) -> f64 {
    let bytes = 2 + 9 + hops * hash_size + hops.div_ceil(2);
    1500.0 + ((hops + 1) as f64) * (3.0 * lora_airtime_ms(bytes, radio) + 80.0)
}

/// A datagram's payload for `plain` bytes: two one-byte hashes and a MAC, then 16-byte blocks.
pub fn sealed_bytes(plain: usize) -> usize {
    4 + plain.div_ceil(16) * 16
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ReplyWay {
    pub hops: usize,
    pub hash_size: usize,
    pub flood: bool,
}

#[derive(Clone, Copy, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ReplySize {
    pub ask_bytes: usize,
    pub answer_bytes: usize,
    pub hold_ms: f64,
}

/// The longest a node should take to answer a request, ms.
pub fn reply_budget_ms(way: ReplyWay, size: ReplySize, radio: AirtimeRadio) -> f64 {
    let path = (way.hops * way.hash_size).div_ceil(2);
    let ask = lora_airtime_ms(2 + path + size.ask_bytes, radio);
    let answer_plain = if way.flood {
        2 + way.hops * way.hash_size + size.answer_bytes
    } else {
        size.answer_bytes
    };
    let answer = lora_airtime_ms(2 + path + sealed_bytes(answer_plain), radio);
    let pause = if way.flood { 2.5 } else { 1.5 };
    1500.0
        + size.hold_ms
        + ((way.hops + 1) as f64) * (ask + answer + 160.0)
        + (way.hops as f64) * pause * (ask + answer)
}

/// How long a repeater's neighbours take to answer `discover.neighbors`, ms.
pub fn neighbour_search_ms(radio: AirtimeRadio) -> f64 {
    (1500.0 + 20.0 * lora_airtime_ms(40, radio)).min(60_000.0)
}
