/**
 * PeerData airtime, flood-cooldown, turnaround, and RX-busy guard — backed by Rust
 * `meshcore-session::peer_data_guard` via WASM (same logic as Android & Desktop).
 */

import * as wasm from "@meshnet/meshcore-wasm";
import type { AirtimeRadio } from "./protocol/airtime.js";

export interface PeerDataPolicy {
  maxAttempts: number;
  directTriesBeforeBackoff: number;
  backoffMs: readonly number[];
  jitterFraction: number;
  directTimeoutMultiplier: number;
  minDirectTimeoutMs: number;
  maxDirectTimeoutMs: number;
  floodTimeoutMultiplier: number;
  minFloodTimeoutMs: number;
  maxFloodTimeoutMs: number;
  maxDirectHops: number;
  floodCooldownMs: number;
  maxFloodPayloadBytes: number;
  rxTurnaroundMs: number;
  budgetWindowMs: number;
  maxPacketsPerWindow: number;
  maxAirtimeFraction: number;
  rxBusyWindowMs: number;
  rxBusyMaxPackets: number;
  rxBusyMaxAirtimeFraction: number;
  rxBusyDeferMs: number;
  maxQueuePerPeer: number;
  random?: (() => number) | undefined;
}

export const DEFAULT_PEER_DATA_POLICY: Readonly<PeerDataPolicy> = {
  maxAttempts: 4,
  directTriesBeforeBackoff: 2,
  backoffMs: [15_000, 45_000],
  jitterFraction: 0.2,
  directTimeoutMultiplier: 1.6,
  minDirectTimeoutMs: 6_000,
  maxDirectTimeoutMs: 30_000,
  floodTimeoutMultiplier: 2.0,
  minFloodTimeoutMs: 12_000,
  maxFloodTimeoutMs: 45_000,
  maxDirectHops: 3,
  floodCooldownMs: 90_000,
  maxFloodPayloadBytes: 64,
  rxTurnaroundMs: 1_000,
  budgetWindowMs: 60_000,
  maxPacketsPerWindow: 10,
  maxAirtimeFraction: 0.015,
  rxBusyWindowMs: 10_000,
  rxBusyMaxPackets: 12,
  rxBusyMaxAirtimeFraction: 0.25,
  rxBusyDeferMs: 2_500,
  maxQueuePerPeer: 8,
};

export const FALLBACK_AIRTIME_RADIO: Readonly<AirtimeRadio> = {
  bandwidthHz: 62_500,
  spreadingFactor: 7,
  codingRate: 7,
};

export interface PeerDataRouteStatus {
  contactKey: string;
  peerPrefix: string;
  mode: "direct" | "flood";
  hops: number | null;
  manual: boolean;
  healthy: boolean;
  floodCooldownRemainingMs: number;
  queuedCount: number;
  airtimeWaitMs: number;
  channelBusy: boolean;
}

export type PeerDataDeferReason = "turnaround" | "channel_busy" | "airtime_budget" | "flood_cooldown";

export interface PeerDataDelayCheck {
  delayMs: number;
  reason?: PeerDataDeferReason;
}

export function resolvePeerDataPolicy(overrides?: Partial<PeerDataPolicy>): PeerDataPolicy {
  if (!overrides) return { ...DEFAULT_PEER_DATA_POLICY };
  return {
    ...DEFAULT_PEER_DATA_POLICY,
    ...overrides,
    backoffMs: overrides.backoffMs ? [...overrides.backoffMs] : [...DEFAULT_PEER_DATA_POLICY.backoffMs],
  };
}

export function peerDataAirtimeMs(
  payloadBytes: number,
  hops: number,
  hashSize: number,
  radio: AirtimeRadio = FALLBACK_AIRTIME_RADIO,
): number {
  return wasm.peerDataAirtimeMs(Math.max(0, payloadBytes), Math.max(0, hops), Math.max(1, hashSize), radio);
}

export class PeerDataGuard {
  readonly policy: PeerDataPolicy;
  private readonly inner: wasm.WasmPeerDataGuard;

  constructor(policy?: Partial<PeerDataPolicy>) {
    this.policy = resolvePeerDataPolicy(policy);
    const { random: _random, ...rustPolicy } = this.policy;
    this.inner = new wasm.WasmPeerDataGuard({
      ...rustPolicy,
      backoffMs: [...rustPolicy.backoffMs],
      fixedRandom: null,
    });
  }

  recordTx(contactKey: string, airtimeMs: number, flood: boolean, now: number): void {
    this.inner.recordTx(contactKey, airtimeMs, flood, now);
  }

  recordPeerRx(contactKey: string, now: number): void {
    this.inner.recordPeerRx(contactKey, now);
  }

  recordChannelRx(rawBytes: number, now: number, radio: AirtimeRadio = FALLBACK_AIRTIME_RADIO): void {
    this.inner.recordChannelRx(Math.max(0, rawBytes), now, radio);
  }

  turnaroundRemainingMs(contactKey: string, now: number): number {
    return this.inner.turnaroundRemainingMs(contactKey, now);
  }

  floodCooldownRemainingMs(contactKey: string, now: number): number {
    return this.inner.floodCooldownRemainingMs(contactKey, now);
  }

  isChannelBusy(now: number): boolean {
    return this.inner.isChannelBusy(now);
  }

  airtimeWaitMs(nextAirtimeMs: number, now: number): number {
    return this.inner.airtimeWaitMs(nextAirtimeMs, now);
  }

  checkTransmitDelay(
    contactKey: string, nextAirtimeMs: number, willFlood: boolean, now: number, interactiveApp?: number,
  ): PeerDataDelayCheck {
    const res = this.inner.checkTransmitDelay(contactKey, nextAirtimeMs, willFlood, now, interactiveApp) as PeerDataDelayCheck;
    return res.reason ? { delayMs: res.delayMs, reason: res.reason } : { delayMs: 0 };
  }

  ackTimeoutMs(estTimeoutMs: number, flood: boolean): number {
    return this.inner.ackTimeoutMs(estTimeoutMs, flood);
  }

  nextWaitMs(attempt: number, willRetry: boolean, estTimeoutMs: number, flood: boolean): number {
    const rand = this.policy.random ? this.policy.random() : Math.random();
    return this.inner.nextWaitMs(attempt, willRetry, estTimeoutMs, flood, rand);
  }

  applyJitter(ms: number): number {
    const rand = this.policy.random ? this.policy.random() : Math.random();
    return this.inner.applyJitter(ms, rand);
  }

  resetChannelState(): void {
    this.inner.resetChannelState();
  }
}
