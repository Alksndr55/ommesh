import assert from "node:assert/strict";
import { test } from "node:test";
import {
  DEFAULT_PEER_DATA_POLICY,
  FALLBACK_AIRTIME_RADIO,
  PeerDataGuard,
  peerDataAirtimeMs,
} from "./peerDataGuard.js";

test("peerDataAirtimeMs scales with payload size and hop count", () => {
  const shortDirect = peerDataAirtimeMs(6, 1, 2, FALLBACK_AIRTIME_RADIO);
  const longDirect = peerDataAirtimeMs(120, 1, 2, FALLBACK_AIRTIME_RADIO);
  const shortFourHop = peerDataAirtimeMs(6, 4, 2, FALLBACK_AIRTIME_RADIO);
  assert.ok(shortDirect > 150 && shortDirect < 300, `expected ~205ms for 6B 1-hop, got ${shortDirect}`);
  assert.ok(longDirect > shortDirect * 2, `expected long payload > 2x short, got ${longDirect} vs ${shortDirect}`);
  assert.ok(shortFourHop > shortDirect, `expected 4-hop > 1-hop, got ${shortFourHop} vs ${shortDirect}`);
});

test("PeerDataGuard enforces rolling airtime and packet-rate budget without starving slow presets", () => {
  const guard = new PeerDataGuard({
    budgetWindowMs: 60_000,
    maxPacketsPerWindow: 10,
    maxAirtimeFraction: 0.015, // 900 ms / 60s
  });

  // Empty window always allows 1 packet, even if a single packet exceeds 900 ms (e.g. SF11).
  assert.equal(guard.airtimeWaitMs(1200, 100_000), 0);

  // Record 4 packets of 220 ms each = 880 ms <= 900 ms -> all fit.
  guard.recordTx("peerA", 220, false, 100_000);
  guard.recordTx("peerA", 220, false, 101_000);
  guard.recordTx("peerA", 220, false, 102_000);
  guard.recordTx("peerA", 220, false, 103_000);
  // 5th packet (220 ms) pushes total to 1100 ms > 900 ms -> must wait until oldest (100_000) ages out at 160_000.
  const wait = guard.airtimeWaitMs(220, 104_000);
  assert.equal(wait, 56_000);

  // Once oldest ages out (t = 160_001), remaining is 660 ms + 220 ms = 880 ms <= 900 ms -> ready!
  assert.equal(guard.airtimeWaitMs(220, 160_001), 0);

  // Packet count cap also applies even for tiny airtime packets.
  const fastGuard = new PeerDataGuard({
    budgetWindowMs: 60_000,
    maxPacketsPerWindow: 3,
    maxAirtimeFraction: 0.5,
  });
  fastGuard.recordTx("peerA", 10, false, 1_000);
  fastGuard.recordTx("peerA", 10, false, 2_000);
  fastGuard.recordTx("peerA", 10, false, 3_000);
  assert.equal(fastGuard.airtimeWaitMs(10, 4_000), 57_000);
  assert.equal(fastGuard.airtimeWaitMs(10, 61_001), 0);
});

test("pace direct game sends without bypassing the shared rolling limit", () => {
  const guard = new PeerDataGuard();
  const short = peerDataAirtimeMs(8, 0, 1);
  const long = peerDataAirtimeMs(11, 0, 1);
  guard.recordTx("alice", short, false, 1_000);
  for (const appId of [0x0100, 0x0101, 0x0102]) {
    assert.deepEqual(guard.checkTransmitDelay("bob", short, false, 11_000, appId), {
      delayMs: 5_000, reason: "airtime_budget",
    });
    assert.equal(guard.checkTransmitDelay("bob", short, false, 16_000, appId).delayMs, 0);
  }
  // Other apps, retries and flood retain their own scheduling.
  assert.equal(guard.checkTransmitDelay("bob", short, false, 11_000, 0x1234).delayMs, 0);
  assert.equal(guard.checkTransmitDelay("bob", short, false, 11_000).delayMs, 0);
  assert.equal(guard.checkTransmitDelay("bob", short, true, 11_000, 0x0100).delayMs, 0);
  guard.recordTx("bob", long, false, 16_000);
  guard.resetChannelState();
  assert.equal(guard.checkTransmitDelay("alice", long, false, 26_000, 0x0102).delayMs, 10_000);
  guard.recordTx("alice", short, false, 27_000);
  guard.recordTx("bob", short, false, 28_000);
  // A retry or another app consumed the remaining budget. Pacing alone would allow t=43s.
  assert.equal(guard.checkTransmitDelay("alice", short, false, 43_000, 0x0101).delayMs, 18_000);
  assert.equal(guard.checkTransmitDelay("alice", short, false, 61_000, 0x0101).delayMs, 0);
});

test("PeerDataGuard enforces RX->TX turnaround, flood cooldown and logRxData channel busyness", () => {
  const guard = new PeerDataGuard({
    rxTurnaroundMs: 1_000,
    floodCooldownMs: 90_000,
    rxBusyWindowMs: 10_000,
    rxBusyMaxPackets: 4,
    rxBusyMaxAirtimeFraction: 0.25,
    rxBusyDeferMs: 2_500,
  });

  // RX->TX turnaround pause
  guard.recordPeerRx("peerA", 10_000);
  assert.equal(guard.turnaroundRemainingMs("peerA", 10_200), 800);
  assert.equal(guard.turnaroundRemainingMs("peerA", 11_000), 0);
  assert.deepEqual(guard.checkTransmitDelay("peerA", 100, false, 10_200), {
    delayMs: 800,
    reason: "turnaround",
  });

  // Flood cooldown applies per peer only to flood TX
  guard.recordTx("peerA", 200, true, 20_000);
  assert.equal(guard.floodCooldownRemainingMs("peerA", 30_000), 80_000);
  assert.equal(guard.floodCooldownRemainingMs("peerB", 30_000), 0);
  assert.deepEqual(guard.checkTransmitDelay("peerA", 200, true, 30_000), {
    delayMs: 80_000,
    reason: "flood_cooldown",
  });
  // Direct TX to peerA is not blocked by flood cooldown
  assert.deepEqual(guard.checkTransmitDelay("peerA", 200, false, 30_000), { delayMs: 0 });

  // Channel busyness from logRxData
  assert.equal(guard.isChannelBusy(50_000), false);
  guard.recordChannelRx(36, 50_000, FALLBACK_AIRTIME_RADIO);
  guard.recordChannelRx(36, 50_500, FALLBACK_AIRTIME_RADIO);
  guard.recordChannelRx(36, 51_000, FALLBACK_AIRTIME_RADIO);
  guard.recordChannelRx(36, 51_500, FALLBACK_AIRTIME_RADIO);
  assert.equal(guard.isChannelBusy(52_000), true);
  assert.deepEqual(guard.checkTransmitDelay("peerB", 100, false, 52_000), {
    delayMs: 2_500,
    reason: "channel_busy",
  });
  // After rxBusyWindowMs passes, channel is quiet again.
  assert.equal(guard.isChannelBusy(62_001), false);
});

test("PeerDataGuard computes direct/flood ACK timeouts, exponential backoff and ±20% jitter", () => {
  const low = new PeerDataGuard({ ...DEFAULT_PEER_DATA_POLICY, random: () => 0 });
  const mid = new PeerDataGuard({ ...DEFAULT_PEER_DATA_POLICY, random: () => 0.5 });
  const high = new PeerDataGuard({ ...DEFAULT_PEER_DATA_POLICY, random: () => 1 });

  // Direct timeout floor 6s, multiplier 1.6
  assert.equal(mid.ackTimeoutMs(2_000, false), 6_000);
  assert.equal(mid.ackTimeoutMs(5_000, false), 8_000);
  // Flood timeout floor 12s, multiplier 2.0
  assert.equal(mid.ackTimeoutMs(4_244, true), 12_000);
  assert.equal(mid.ackTimeoutMs(8_000, true), 16_000);

  // Attempt 0 -> attempt 1 (still within directTriesBeforeBackoff = 2): base 6s
  assert.equal(mid.nextWaitMs(0, true, 2_000, false), 6_000);
  // Attempt 1 -> attempt 2: backoff[0] = 15s
  assert.equal(mid.nextWaitMs(1, true, 2_000, false), 15_000);
  // Attempt 2 -> attempt 3: backoff[1] = 45s
  assert.equal(mid.nextWaitMs(2, true, 2_000, false), 45_000);
  // Final attempt (willRetry = false): no backoff, just base ACK wait
  assert.equal(mid.nextWaitMs(3, false, 2_000, false), 6_000);

  // Jitter ±20% on 15s -> 12s .. 18s
  assert.equal(low.nextWaitMs(1, true, 2_000, false), 12_000);
  assert.equal(high.nextWaitMs(1, true, 2_000, false), 18_000);
});
