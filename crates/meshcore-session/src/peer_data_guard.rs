//! Client-side MCRS v2 `peerData` traffic guard shared across all platforms
//! (Android, iOS, desktop, and WASM via `meshcore-session`).
//!
//! Enforces:
//! - RX→TX turnaround pause (`rx_turnaround_ms`) so synchronous mini-app auto-replies
//!   never collide on-air with the radio's own ACK / PATH+ACK.
//! - Rolling global TX airtime & packet-rate budget across all mini-apps.
//! - Observed LoRa channel-busy deferral from `LogRxData`.
//! - Per-peer flood / path-discovery cooldown (`flood_cooldown_ms`).
//! - Flood payload size cap (`max_flood_payload_bytes`) and ACK timeout / backoff math.

use std::collections::{HashMap, VecDeque};

use meshcore_protocol::airtime::{lora_airtime_ms, sealed_bytes, AirtimeRadio};
use serde::{Deserialize, Serialize};

/// Conservative LoRa radio fallback when `self_info` parameters are not yet known
/// (BW 62.5 kHz, SF7, CR 4/7).
pub const FALLBACK_AIRTIME_RADIO: AirtimeRadio = AirtimeRadio {
    bandwidth_hz: 62_500.0,
    spreading_factor: 7,
    coding_rate: 7,
};

/// Policy governing MCRS v2 `peerData` traffic so mini-apps (including buggy or
/// third-party ones) cannot saturate a shared LoRa mesh or trigger flood storms.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PeerDataPolicy {
    /// Maximum attempts per packet (upper cap even if caller requests more).
    pub max_attempts: u8,
    /// Number of normal direct tries before exponential backoff / path discovery kicks in.
    pub direct_tries_before_backoff: u8,
    /// Backoff waits (ms) for retries after the initial direct tries.
    pub backoff_ms: Vec<u64>,
    /// Multiplicative ±jitter applied to retry waits (`0.0..=0.5`).
    pub jitter_fraction: f64,
    /// Direct ACK timeout multiplier and bounds (ms).
    pub direct_timeout_multiplier: f64,
    pub min_direct_timeout_ms: u64,
    pub max_direct_timeout_ms: u64,
    /// Flood ACK timeout multiplier and bounds (ms).
    pub flood_timeout_multiplier: f64,
    pub min_flood_timeout_ms: u64,
    pub max_flood_timeout_ms: u64,
    /// Maximum direct hop count considered healthy for interactive mini-app traffic.
    pub max_direct_hops: u8,
    /// Minimum interval (ms) between flood transmissions / path discoveries to the same peer.
    pub flood_cooldown_ms: i64,
    /// Maximum payload bytes permitted in a flood transmission; larger payloads require a direct route.
    pub max_flood_payload_bytes: usize,
    /// Minimum guard pause (ms) after receiving a peerData packet from a peer before transmitting back.
    pub rx_turnaround_ms: i64,
    /// Rolling window (ms) for the global mini-app TX airtime & packet-rate budget.
    pub budget_window_ms: i64,
    /// Maximum peerData radio transmissions per `budget_window_ms` across all mini-apps.
    pub max_packets_per_window: usize,
    /// Maximum local TX airtime fraction (`0..1`) per `budget_window_ms` across all mini-apps.
    pub max_airtime_fraction: f64,
    /// Rolling window (ms) over `LogRxData` used to detect heavy channel traffic.
    pub rx_busy_window_ms: i64,
    /// Defer TX/retries if observed RX packet count in `rx_busy_window_ms` reaches this threshold.
    pub rx_busy_max_packets: usize,
    /// Defer TX/retries if observed RX airtime fraction in `rx_busy_window_ms` reaches this threshold.
    pub rx_busy_max_airtime_fraction: f64,
    /// Re-check delay (ms) when deferring due to a busy channel.
    pub rx_busy_defer_ms: u64,
    /// Maximum queued (waiting, not yet in-flight) packets per peer.
    pub max_queue_per_peer: usize,
    /// Optional fixed `[0, 1)` random value for deterministic jitter in tests.
    #[serde(skip)]
    pub fixed_random: Option<f64>,
}

impl Default for PeerDataPolicy {
    fn default() -> Self {
        Self {
            max_attempts: 4,
            direct_tries_before_backoff: 2,
            backoff_ms: vec![15_000, 45_000],
            jitter_fraction: 0.2,
            direct_timeout_multiplier: 1.6,
            min_direct_timeout_ms: 6_000,
            max_direct_timeout_ms: 30_000,
            flood_timeout_multiplier: 2.0,
            min_flood_timeout_ms: 12_000,
            max_flood_timeout_ms: 45_000,
            max_direct_hops: 3,
            flood_cooldown_ms: 90_000,
            max_flood_payload_bytes: 64,
            rx_turnaround_ms: 1_000,
            budget_window_ms: 60_000,
            max_packets_per_window: 10,
            max_airtime_fraction: 0.015,
            rx_busy_window_ms: 10_000,
            rx_busy_max_packets: 12,
            rx_busy_max_airtime_fraction: 0.25,
            rx_busy_defer_ms: 2_500,
            max_queue_per_peer: 8,
            fixed_random: None,
        }
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum PeerDataDeferReason {
    Turnaround,
    ChannelBusy,
    AirtimeBudget,
    FloodCooldown,
}

impl PeerDataDeferReason {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Turnaround => "turnaround",
            Self::ChannelBusy => "channel_busy",
            Self::AirtimeBudget => "airtime_budget",
            Self::FloodCooldown => "flood_cooldown",
        }
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PeerDataDelayCheck {
    pub delay_ms: u64,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub reason: Option<PeerDataDeferReason>,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PeerDataRouteStatus {
    pub contact_key: String,
    pub peer_prefix: String,
    /// `"direct"` or `"flood"`.
    pub mode: String,
    pub hops: Option<u8>,
    pub manual: bool,
    pub healthy: bool,
    pub flood_cooldown_remaining_ms: u64,
    pub queued_count: u32,
    pub airtime_wait_ms: u64,
    pub channel_busy: bool,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PeerDataSendOptions {
    pub retry: bool,
    pub max_attempts: Option<u8>,
    /// Replaces any queued (not yet transmitted) packet for the same `(contact_key, app_id, replace_key)`.
    pub replace_key: Option<String>,
    /// When true, refuses to flood (never resets route and rejects if contact has no direct route).
    pub direct_only: bool,
}

impl Default for PeerDataSendOptions {
    fn default() -> Self {
        Self {
            retry: true,
            max_attempts: None,
            replace_key: None,
            direct_only: false,
        }
    }
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PeerDataSendResult {
    pub packet_id: String,
    pub flood: bool,
    pub ack_tag: u32,
    pub est_timeout_ms: u32,
    pub queued: bool,
    pub coalesced: bool,
}

#[derive(Clone, Copy, Debug)]
struct TimedAirtime {
    at_ms: i64,
    airtime_ms: f64,
}

/// Estimates wire-level time on air (ms) for an outbound MCRS v2 `TXT_TYPE_PEER_DATA`
/// packet of `payload_bytes` travelling through `hops` relays.
pub fn peer_data_airtime_ms(
    payload_bytes: usize,
    hops: usize,
    hash_size: usize,
    radio: AirtimeRadio,
) -> f64 {
    let path_bytes = hops * hash_size.max(1);
    // 2 bytes header/path_len + path + sealed(timestamp(4) + flags(1) + appId(2) + len(1) + payload)
    let wire_bytes = 2 + path_bytes + sealed_bytes(8 + payload_bytes);
    lora_airtime_ms(wire_bytes, radio)
}

/// Tracks client-side peerData TX airtime budget, per-peer flood cooldowns,
/// RX→TX turnaround pauses, and observed LoRa channel busyness from `LogRxData`.
#[derive(Clone, Debug)]
pub struct PeerDataGuard {
    policy: PeerDataPolicy,
    tx_log: VecDeque<TimedAirtime>,
    rx_log: VecDeque<TimedAirtime>,
    last_flood_by_peer: HashMap<String, i64>,
    last_rx_by_peer: HashMap<String, i64>,
    rng_state: u64,
}

impl Default for PeerDataGuard {
    fn default() -> Self {
        Self::new(PeerDataPolicy::default())
    }
}

impl PeerDataGuard {
    pub fn new(policy: PeerDataPolicy) -> Self {
        Self {
            policy,
            tx_log: VecDeque::new(),
            rx_log: VecDeque::new(),
            last_flood_by_peer: HashMap::new(),
            last_rx_by_peer: HashMap::new(),
            rng_state: 0x9e37_79b9_7f4a_7c15,
        }
    }

    pub fn policy(&self) -> &PeerDataPolicy {
        &self.policy
    }

    pub fn set_policy(&mut self, policy: PeerDataPolicy) {
        self.policy = policy;
    }

    fn prune_tx(&mut self, now_ms: i64) {
        let cutoff = now_ms - self.policy.budget_window_ms;
        while let Some(front) = self.tx_log.front() {
            if front.at_ms <= cutoff {
                self.tx_log.pop_front();
            } else {
                break;
            }
        }
    }

    fn prune_rx(&mut self, now_ms: i64) {
        let cutoff = now_ms - self.policy.rx_busy_window_ms;
        while let Some(front) = self.rx_log.front() {
            if front.at_ms <= cutoff {
                self.rx_log.pop_front();
            } else {
                break;
            }
        }
    }

    /// Records an outbound peerData radio transmission (initial or retry).
    pub fn record_tx(&mut self, contact_key: &str, airtime_ms: f64, flood: bool, now_ms: i64) {
        self.prune_tx(now_ms);
        self.tx_log.push_back(TimedAirtime {
            at_ms: now_ms,
            airtime_ms: airtime_ms.max(1.0),
        });
        if flood {
            self.last_flood_by_peer
                .insert(contact_key.to_string(), now_ms);
        }
    }

    /// Records an incoming non-mirrored peerData datagram from `contact_key`.
    pub fn record_peer_rx(&mut self, contact_key: &str, now_ms: i64) {
        self.last_rx_by_peer
            .insert(contact_key.to_string(), now_ms);
    }

    /// Records any raw LoRa packet heard via `LogRxData` to measure channel load.
    pub fn record_channel_rx(&mut self, raw_bytes: usize, now_ms: i64, radio: AirtimeRadio) {
        self.prune_rx(now_ms);
        let airtime_ms = lora_airtime_ms(raw_bytes.max(2), radio);
        self.rx_log.push_back(TimedAirtime {
            at_ms: now_ms,
            airtime_ms,
        });
    }

    /// Remaining RX→TX turnaround wait (ms) before transmitting back to `contact_key`.
    pub fn turnaround_remaining_ms(&self, contact_key: &str, now_ms: i64) -> u64 {
        let Some(&last) = self.last_rx_by_peer.get(contact_key) else {
            return 0;
        };
        (self.policy.rx_turnaround_ms - (now_ms - last)).max(0) as u64
    }

    /// Remaining cooldown (ms) before another flood TX / path discovery is allowed for `contact_key`.
    pub fn flood_cooldown_remaining_ms(&self, contact_key: &str, now_ms: i64) -> u64 {
        let Some(&last) = self.last_flood_by_peer.get(contact_key) else {
            return 0;
        };
        (self.policy.flood_cooldown_ms - (now_ms - last)).max(0) as u64
    }

    /// Whether observed `LogRxData` indicates heavy channel load right now.
    pub fn is_channel_busy(&self, now_ms: i64) -> bool {
        let cutoff = now_ms - self.policy.rx_busy_window_ms;
        let mut count = 0usize;
        let mut total_ms = 0.0_f64;
        for item in &self.rx_log {
            if item.at_ms > cutoff {
                count += 1;
                total_ms += item.airtime_ms;
            }
        }
        if count >= self.policy.rx_busy_max_packets {
            return true;
        }
        total_ms >= (self.policy.rx_busy_window_ms as f64) * self.policy.rx_busy_max_airtime_fraction
    }

    /// Remaining ms before the rolling airtime & packet-rate budget permits sending
    /// a packet of `next_airtime_ms`. Always returns 0 when the rolling window is empty
    /// so slow LoRa presets (SF10/SF11) never starve permanently.
    pub fn airtime_wait_ms(&self, next_airtime_ms: f64, now_ms: i64) -> u64 {
        let cutoff = now_ms - self.policy.budget_window_ms;
        let mut active: Vec<TimedAirtime> = self
            .tx_log
            .iter()
            .copied()
            .filter(|e| e.at_ms > cutoff)
            .collect();
        if active.is_empty() {
            return 0;
        }
        let max_airtime_ms =
            (self.policy.budget_window_ms as f64) * self.policy.max_airtime_fraction;
        let mut count = active.len();
        let mut total_airtime: f64 = active.iter().map(|e| e.airtime_ms).sum();

        if count + 1 <= self.policy.max_packets_per_window
            && total_airtime + next_airtime_ms <= max_airtime_ms
        {
            return 0;
        }

        // Walk oldest-first until enough slots and airtime have aged out of the window.
        let mut expire_at = active[0].at_ms + self.policy.budget_window_ms;
        for entry in active.drain(..) {
            count -= 1;
            total_airtime -= entry.airtime_ms;
            expire_at = entry.at_ms + self.policy.budget_window_ms;
            if count == 0
                || (count + 1 <= self.policy.max_packets_per_window
                    && total_airtime + next_airtime_ms <= max_airtime_ms)
            {
                break;
            }
        }
        ((expire_at - now_ms).max(1)) as u64
    }

    /// Spread new direct game sends over the existing window. The hard guard is
    /// still authoritative for all apps, including sync packets and retries.
    pub fn check_initial_delay(
        &mut self,
        contact_key: &str,
        next_airtime_ms: f64,
        will_flood: bool,
        now_ms: i64,
        interactive_app: Option<u16>,
    ) -> PeerDataDelayCheck {
        let mut delay = self.check_transmit_delay(contact_key, next_airtime_ms, will_flood, now_ms);
        // Catalog ids for chess, checkers and battleship. Keep other mini-apps'
        // burst behavior, and don't add pacing to route discovery.
        if will_flood || !matches!(interactive_app, Some(0x0100..=0x0102)) {
            return delay;
        }
        let Some(last) = self.tx_log.back() else {
            return delay;
        };
        let window = self.policy.budget_window_ms;
        let capacity = window as f64 * self.policy.max_airtime_fraction;
        // Count whole packets, not fractional slots. At 190.976 ms / packet
        // four fit in 900 ms: space them by 15 s, not 12.73 s. Use the
        // upcoming size so a short shot after a larger READY is not charged
        // the READY interval. The rolling check above counts the actual mix.
        let slots = (capacity / next_airtime_ms.max(1.0)).floor() as usize;
        if slots >= 2 && slots < self.policy.max_packets_per_window {
            let spacing = (window as u64).div_ceil(slots as u64);
            let elapsed = now_ms.saturating_sub(last.at_ms).max(0) as u64;
            let wait = spacing.saturating_sub(elapsed);
            if wait > delay.delay_ms {
                delay.delay_ms = wait;
                delay.reason = Some(PeerDataDeferReason::AirtimeBudget);
            }
        }
        delay
    }

    /// Computes whether a peerData transmission can go out right now or must wait
    /// (checking flood cooldown, RX→TX turnaround, channel busyness, and airtime budget).
    pub fn check_transmit_delay(
        &mut self,
        contact_key: &str,
        next_airtime_ms: f64,
        will_flood: bool,
        now_ms: i64,
    ) -> PeerDataDelayCheck {
        self.prune_tx(now_ms);
        self.prune_rx(now_ms);
        let mut delay_ms = 0u64;
        let mut reason: Option<PeerDataDeferReason> = None;

        if will_flood {
            let flood_wait = self.flood_cooldown_remaining_ms(contact_key, now_ms);
            if flood_wait > delay_ms {
                delay_ms = flood_wait;
                reason = Some(PeerDataDeferReason::FloodCooldown);
            }
        }

        let budget_wait = self.airtime_wait_ms(next_airtime_ms, now_ms);
        if budget_wait > delay_ms {
            delay_ms = budget_wait;
            reason = Some(PeerDataDeferReason::AirtimeBudget);
        }

        if self.is_channel_busy(now_ms) && self.policy.rx_busy_defer_ms > delay_ms {
            delay_ms = self.policy.rx_busy_defer_ms;
            reason = Some(PeerDataDeferReason::ChannelBusy);
        }

        let turnaround_wait = self.turnaround_remaining_ms(contact_key, now_ms);
        if turnaround_wait > delay_ms {
            delay_ms = turnaround_wait;
            reason = Some(PeerDataDeferReason::Turnaround);
        }

        PeerDataDelayCheck { delay_ms, reason }
    }

    /// Base ACK wait window (ms) before considering a sent attempt unanswered.
    pub fn ack_timeout_ms(&self, est_timeout_ms: u64, flood: bool) -> u64 {
        if flood {
            let scaled = ((est_timeout_ms as f64) * self.policy.flood_timeout_multiplier).round() as u64;
            scaled.clamp(self.policy.min_flood_timeout_ms, self.policy.max_flood_timeout_ms)
        } else {
            let scaled = ((est_timeout_ms as f64) * self.policy.direct_timeout_multiplier).round() as u64;
            scaled.clamp(self.policy.min_direct_timeout_ms, self.policy.max_direct_timeout_ms)
        }
    }

    /// Total wait (ms) after sending `attempt` before either retrying `attempt + 1`
    /// or giving up as `unconfirmed`.
    pub fn next_wait_ms(
        &mut self,
        attempt: u8,
        will_retry: bool,
        est_timeout_ms: u64,
        flood: bool,
        now_ms: i64,
    ) -> u64 {
        let base = self.ack_timeout_ms(est_timeout_ms, flood);
        if !will_retry {
            return base;
        }
        let next_attempt = attempt.saturating_add(1);
        let mut target = base;
        if next_attempt >= self.policy.direct_tries_before_backoff
            && !self.policy.backoff_ms.is_empty()
        {
            let idx = (next_attempt - self.policy.direct_tries_before_backoff) as usize;
            let backoff = self.policy.backoff_ms[idx.min(self.policy.backoff_ms.len() - 1)];
            target = target.max(backoff);
        }
        self.apply_jitter(target, now_ms)
    }

    pub fn apply_jitter(&mut self, ms: u64, now_ms: i64) -> u64 {
        let j = self.policy.jitter_fraction.clamp(0.0, 0.5);
        if j == 0.0 {
            return ms.max(1);
        }
        let rand = match self.policy.fixed_random {
            Some(v) => v.clamp(0.0, 1.0),
            None => self.next_unit_f64(now_ms),
        };
        let factor = 1.0 + (rand * 2.0 - 1.0) * j;
        (((ms as f64) * factor).round() as u64).max(1)
    }

    pub fn apply_jitter_with_rand(&self, ms: u64, rand_unit: f64) -> u64 {
        let j = self.policy.jitter_fraction.clamp(0.0, 0.5);
        if j == 0.0 {
            return ms.max(1);
        }
        let rand = self.policy.fixed_random.unwrap_or(rand_unit).clamp(0.0, 1.0);
        let factor = 1.0 + (rand * 2.0 - 1.0) * j;
        (((ms as f64) * factor).round() as u64).max(1)
    }

    pub fn next_wait_ms_with_rand(
        &self,
        attempt: u8,
        will_retry: bool,
        est_timeout_ms: u64,
        flood: bool,
        rand_unit: f64,
    ) -> u64 {
        let base = self.ack_timeout_ms(est_timeout_ms, flood);
        if !will_retry {
            return base;
        }
        let next_attempt = attempt.saturating_add(1);
        let mut target = base;
        if next_attempt >= self.policy.direct_tries_before_backoff
            && !self.policy.backoff_ms.is_empty()
        {
            let idx = (next_attempt - self.policy.direct_tries_before_backoff) as usize;
            let backoff = self.policy.backoff_ms[idx.min(self.policy.backoff_ms.len() - 1)];
            target = target.max(backoff);
        }
        self.apply_jitter_with_rand(target, rand_unit)
    }

    fn next_unit_f64(&mut self, salt: i64) -> f64 {
        // Simple xorshift64* mixed with timestamp salt — deterministic, no std/OS RNG needed (works in WASM too).
        let mut x = self.rng_state ^ (salt as u64).wrapping_mul(0xbf58_476d_1ce4_e5b9);
        if x == 0 {
            x = 0x9e37_79b9_7f4a_7c15;
        }
        x ^= x >> 12;
        x ^= x << 25;
        x ^= x >> 27;
        self.rng_state = x;
        let out = x.wrapping_mul(0x2545_f491_4f6c_dd1d);
        ((out >> 11) as f64) / ((1u64 << 53) as f64)
    }

    /// Clears transient per-connection RX/busy state on reconnect; keeps flood/TX budget intact across brief reconnects.
    pub fn reset_channel_state(&mut self) {
        self.rx_log.clear();
        self.last_rx_by_peer.clear();
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn turnaround_enforces_1000ms_guard() {
        let mut g = PeerDataGuard::default();
        g.record_peer_rx("aa", 10_000);
        assert_eq!(g.turnaround_remaining_ms("aa", 10_200), 800);
        let chk = g.check_transmit_delay("aa", 150.0, false, 10_200);
        assert_eq!(chk.delay_ms, 800);
        assert_eq!(chk.reason, Some(PeerDataDeferReason::Turnaround));
        assert_eq!(g.turnaround_remaining_ms("aa", 11_000), 0);
        assert_eq!(g.check_transmit_delay("aa", 150.0, false, 11_000).delay_ms, 0);
    }

    #[test]
    fn flood_cooldown_blocks_second_flood_for_90s() {
        let mut g = PeerDataGuard::default();
        g.record_tx("aa", 200.0, true, 50_000);
        assert_eq!(g.flood_cooldown_remaining_ms("aa", 60_000), 80_000);
        let chk = g.check_transmit_delay("aa", 200.0, true, 60_000);
        assert_eq!(chk.delay_ms, 80_000);
        assert_eq!(chk.reason, Some(PeerDataDeferReason::FloodCooldown));
        // Direct TX to the same peer is unaffected by flood cooldown.
        assert_eq!(g.check_transmit_delay("aa", 200.0, false, 60_000).delay_ms, 0);
        assert_eq!(g.flood_cooldown_remaining_ms("aa", 140_000), 0);
    }

    #[test]
    fn airtime_budget_limits_rate_and_never_starves_empty_window() {
        let mut g = PeerDataGuard::default();
        // Empty window allows even a huge slow-SF packet.
        assert_eq!(g.airtime_wait_ms(5_000.0, 1_000), 0);
        // Budget is 1.5% of 60s = 900ms. Record 4 packets x 220ms = 880ms.
        for i in 0..4 {
            g.record_tx("aa", 220.0, false, 10_000 + i * 1_000);
        }
        // 880 + 220 > 900 -> must wait until oldest (10_000) ages out at 70_000.
        assert_eq!(g.airtime_wait_ms(220.0, 15_000), 55_000);
        // Once oldest ages out, 660 + 220 <= 900 -> allowed.
        assert_eq!(g.airtime_wait_ms(220.0, 70_000), 0);
    }

    #[test]
    fn channel_busy_defers_when_rx_load_is_high() {
        let mut g = PeerDataGuard::default();
        for i in 0..12 {
            g.record_channel_rx(24, 1_000 + i * 100, FALLBACK_AIRTIME_RADIO);
        }
        assert!(g.is_channel_busy(2_500));
        let chk = g.check_transmit_delay("aa", 150.0, false, 2_500);
        assert_eq!(chk.delay_ms, g.policy().rx_busy_defer_ms);
        assert_eq!(chk.reason, Some(PeerDataDeferReason::ChannelBusy));
        assert!(!g.is_channel_busy(15_000));
    }

    #[test]
    fn backoff_and_ack_timeout_match_ts_policy() {
        let mut policy = PeerDataPolicy::default();
        policy.fixed_random = Some(0.5); // zero jitter offset
        let mut g = PeerDataGuard::new(policy);
        // Direct attempt 0 -> retry 1: scaled 1.6x clamped [6000, 30000]
        assert_eq!(g.next_wait_ms(0, true, 3_000, false, 100), 6_000);
        assert_eq!(g.next_wait_ms(0, true, 10_000, false, 100), 16_000);
        // Direct attempt 1 -> retry 2 (directTriesBeforeBackoff=2): backoff[0] = 15_000
        assert_eq!(g.next_wait_ms(1, true, 3_000, false, 100), 15_000);
        // Direct attempt 2 -> retry 3: backoff[1] = 45_000
        assert_eq!(g.next_wait_ms(2, true, 3_000, false, 100), 45_000);
        // Flood final wait (will_retry = false): 2.0x clamped [12000, 45000]
        assert_eq!(g.next_wait_ms(0, false, 8_000, true, 100), 16_000);
        assert_eq!(g.next_wait_ms(0, false, 3_000, true, 100), 12_000);
    }

    #[test]
    fn reset_channel_state_keeps_tx_budget_and_flood_cooldown() {
        let mut g = PeerDataGuard::default();
        g.record_peer_rx("aa", 10_000);
        g.record_channel_rx(100, 10_000, FALLBACK_AIRTIME_RADIO);
        g.record_tx("aa", 500.0, true, 10_000);
        g.reset_channel_state();
        assert_eq!(g.turnaround_remaining_ms("aa", 10_100), 0);
        assert!(!g.is_channel_busy(10_100));
        assert!(g.flood_cooldown_remaining_ms("aa", 10_100) > 0);
        assert!(g.airtime_wait_ms(500.0, 10_100) > 0);
    }
}
