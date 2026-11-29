import { loraAirtimeMs, sealedBytes, type AirtimeRadio } from "./protocol/airtime.js";

/**
 * Policy governing MCRS v2 `peerData` traffic so mini-apps (including buggy or
 * third-party ones) cannot saturate a shared LoRa mesh or trigger flood storms.
 */
export interface PeerDataPolicy {
  /** Maximum attempts per packet (upper cap even if caller requests more). */
  maxAttempts: number;
  /** Number of normal direct tries before exponential backoff kicks in. */
  directTriesBeforeBackoff: number;
  /** Backoff waits (ms) for retries after the initial direct tries. */
  backoffMs: readonly number[];
  /** Multiplicative ±jitter applied to retry waits (0..0.5). */
  jitterFraction: number;
  /** Direct ACK timeout multiplier and bounds (ms). */
  directTimeoutMultiplier: number;
  minDirectTimeoutMs: number;
  maxDirectTimeoutMs: number;
  /** Flood ACK timeout multiplier and bounds (ms). */
  floodTimeoutMultiplier: number;
  minFloodTimeoutMs: number;
  maxFloodTimeoutMs: number;
  /** Maximum direct hop count considered healthy for interactive mini-app traffic. */
  maxDirectHops: number;
  /** Minimum interval (ms) between flood transmissions / path discoveries to the same peer. */
  floodCooldownMs: number;
  /** Maximum payload bytes permitted in a flood transmission; larger payloads require a direct route. */
  maxFloodPayloadBytes: number;
  /** Minimum guard pause (ms) after receiving a peerData packet from a peer before transmitting back. */
  rxTurnaroundMs: number;
  /** Rolling window (ms) for the global mini-app TX airtime & packet-rate budget. */
  budgetWindowMs: number;
  /** Maximum peerData radio transmissions per `budgetWindowMs` across all mini-apps (UI + workers). */
  maxPacketsPerWindow: number;
  /** Maximum local TX airtime fraction (0..1) per `budgetWindowMs` across all mini-apps. */
  maxAirtimeFraction: number;
  /** Rolling window (ms) over `logRxData` used to detect heavy channel traffic. */
  rxBusyWindowMs: number;
  /** Defer TX/retries if observed RX packet count in `rxBusyWindowMs` reaches this threshold. */
  rxBusyMaxPackets: number;
  /** Defer TX/retries if observed RX airtime fraction in `rxBusyWindowMs` reaches this threshold. */
  rxBusyMaxAirtimeFraction: number;
  /** Re-check delay (ms) when deferring due to a busy channel. */
  rxBusyDeferMs: number;
  /** Maximum queued (waiting, not yet in-flight) packets per peer. */
  maxQueuePerPeer: number;
  /** Optional random source in [0, 1) for deterministic testing. */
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

/** Conservative LoRa radio fallback when `self` parameters are not yet known (BW 62.5 kHz, SF7, CR 4/7). */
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

interface TimedAirtime {
  at: number;
  airtimeMs: number;
}

export function resolvePeerDataPolicy(overrides?: Partial<PeerDataPolicy>): PeerDataPolicy {
  if (!overrides) return { ...DEFAULT_PEER_DATA_POLICY };
  return {
    ...DEFAULT_PEER_DATA_POLICY,
    ...overrides,
    backoffMs: overrides.backoffMs ? [...overrides.backoffMs] : [...DEFAULT_PEER_DATA_POLICY.backoffMs],
  };
}

/**
 * Estimates wire-level time on air (ms) for an outbound MCRS v2 `TXT_TYPE_PEER_DATA`
 * packet of `payloadBytes` travelling through `hops` relays.
 */
export function peerDataAirtimeMs(
  payloadBytes: number,
  hops: number,
  hashSize: number,
  radio: AirtimeRadio = FALLBACK_AIRTIME_RADIO,
): number {
  const pathBytes = Math.max(0, hops) * Math.max(1, hashSize);
  // 2 bytes header/path_len + path + sealed(timestamp(4) + flags(1) + appId(2) + len(1) + payload)
  const wireBytes = 2 + pathBytes + sealedBytes(8 + Math.max(0, payloadBytes));
  return loraAirtimeMs(wireBytes, radio);
}

/**
 * Tracks client-side peerData TX airtime budget, per-peer flood cooldowns,
 * RX→TX turnaround pauses, and observed LoRa channel busyness from `logRxData`.
 */
export class PeerDataGuard {
  readonly policy: PeerDataPolicy;
  private txLog: TimedAirtime[] = [];
  private rxLog: TimedAirtime[] = [];
  private lastFloodByPeer = new Map<string, number>();
  private lastRxByPeer = new Map<string, number>();

  constructor(policy?: Partial<PeerDataPolicy>) {
    this.policy = resolvePeerDataPolicy(policy);
  }

  private pruneTx(now: number): void {
    const cutoff = now - this.policy.budgetWindowMs;
    while (this.txLog.length > 0 && this.txLog[0]!.at <= cutoff) {
      this.txLog.shift();
    }
  }

  private pruneRx(now: number): void {
    const cutoff = now - this.policy.rxBusyWindowMs;
    while (this.rxLog.length > 0 && this.rxLog[0]!.at <= cutoff) {
      this.rxLog.shift();
    }
  }

  /** Records an outbound peerData radio transmission (initial or retry). */
  recordTx(contactKey: string, airtimeMs: number, flood: boolean, now: number): void {
    this.pruneTx(now);
    this.txLog.push({ at: now, airtimeMs: Math.max(1, airtimeMs) });
    if (flood) this.lastFloodByPeer.set(contactKey, now);
  }

  /** Records an incoming non-mirrored peerData datagram from `contactKey`. */
  recordPeerRx(contactKey: string, now: number): void {
    this.lastRxByPeer.set(contactKey, now);
  }

  /** Records any raw LoRa packet heard via `logRxData` to measure channel load. */
  recordChannelRx(rawBytes: number, now: number, radio: AirtimeRadio = FALLBACK_AIRTIME_RADIO): void {
    this.pruneRx(now);
    const airtimeMs = loraAirtimeMs(Math.max(2, rawBytes), radio);
    this.rxLog.push({ at: now, airtimeMs });
  }

  /** Remaining RX→TX turnaround wait (ms) before transmitting back to `contactKey`. */
  turnaroundRemainingMs(contactKey: string, now: number): number {
    const last = this.lastRxByPeer.get(contactKey);
    if (last === undefined) return 0;
    return Math.max(0, this.policy.rxTurnaroundMs - (now - last));
  }

  /** Remaining cooldown (ms) before another flood TX / path discovery is allowed for `contactKey`. */
  floodCooldownRemainingMs(contactKey: string, now: number): number {
    const last = this.lastFloodByPeer.get(contactKey);
    if (last === undefined) return 0;
    return Math.max(0, this.policy.floodCooldownMs - (now - last));
  }

  /** Whether observed `logRxData` indicates heavy channel load right now. */
  isChannelBusy(now: number): boolean {
    this.pruneRx(now);
    if (this.rxLog.length >= this.policy.rxBusyMaxPackets) return true;
    const totalMs = this.rxLog.reduce((sum, item) => sum + item.airtimeMs, 0);
    return totalMs >= this.policy.rxBusyWindowMs * this.policy.rxBusyMaxAirtimeFraction;
  }

  /**
   * Remaining ms before the rolling airtime & packet-rate budget permits sending
   * a packet of `nextAirtimeMs`. Always returns 0 when the rolling window is empty
   * so slow LoRa presets (SF10/SF11) never starve permanently.
   */
  airtimeWaitMs(nextAirtimeMs: number, now: number): number {
    this.pruneTx(now);
    if (this.txLog.length === 0) return 0;

    const maxAirtimeMs = this.policy.budgetWindowMs * this.policy.maxAirtimeFraction;
    let count = this.txLog.length;
    let totalAirtime = this.txLog.reduce((sum, item) => sum + item.airtimeMs, 0);

    if (count + 1 <= this.policy.maxPacketsPerWindow && totalAirtime + nextAirtimeMs <= maxAirtimeMs) {
      return 0;
    }

    // Walk oldest-first until enough slots and airtime have aged out of the window.
    let expireAt = this.txLog[0]!.at + this.policy.budgetWindowMs;
    for (let i = 0; i < this.txLog.length; i++) {
      const entry = this.txLog[i]!;
      count -= 1;
      totalAirtime -= entry.airtimeMs;
      expireAt = entry.at + this.policy.budgetWindowMs;
      if (count === 0 || (count + 1 <= this.policy.maxPacketsPerWindow && totalAirtime + nextAirtimeMs <= maxAirtimeMs)) {
        break;
      }
    }
    return Math.max(1, Math.ceil(expireAt - now));
  }

  /**
   * Computes whether a peerData transmission can go out right now or must wait
   * (checking flood cooldown, RX→TX turnaround, channel busyness, and airtime budget).
   */
  checkTransmitDelay(contactKey: string, nextAirtimeMs: number, willFlood: boolean, now: number): PeerDataDelayCheck {
    let delayMs = 0;
    let reason: PeerDataDeferReason | undefined;

    if (willFlood) {
      const floodWait = this.floodCooldownRemainingMs(contactKey, now);
      if (floodWait > delayMs) {
        delayMs = floodWait;
        reason = "flood_cooldown";
      }
    }

    const budgetWait = this.airtimeWaitMs(nextAirtimeMs, now);
    if (budgetWait > delayMs) {
      delayMs = budgetWait;
      reason = "airtime_budget";
    }

    if (this.isChannelBusy(now) && this.policy.rxBusyDeferMs > delayMs) {
      delayMs = this.policy.rxBusyDeferMs;
      reason = "channel_busy";
    }

    const turnaroundWait = this.turnaroundRemainingMs(contactKey, now);
    if (turnaroundWait > delayMs) {
      delayMs = turnaroundWait;
      reason = "turnaround";
    }

    return reason ? { delayMs, reason } : { delayMs: 0 };
  }

  /** Base ACK wait window (ms) before considering a sent attempt unanswered. */
  ackTimeoutMs(estTimeoutMs: number, flood: boolean): number {
    if (flood) {
      return Math.max(
        this.policy.minFloodTimeoutMs,
        Math.min(this.policy.maxFloodTimeoutMs, Math.round(estTimeoutMs * this.policy.floodTimeoutMultiplier)),
      );
    }
    return Math.max(
      this.policy.minDirectTimeoutMs,
      Math.min(this.policy.maxDirectTimeoutMs, Math.round(estTimeoutMs * this.policy.directTimeoutMultiplier)),
    );
  }

  /**
   * Total wait (ms) after sending `attempt` before either retrying `attempt + 1`
   * or giving up as `unconfirmed`.
   */
  nextWaitMs(attempt: number, willRetry: boolean, estTimeoutMs: number, flood: boolean): number {
    const base = this.ackTimeoutMs(estTimeoutMs, flood);
    if (!willRetry) return base;
    const nextAttempt = attempt + 1;
    let target = base;
    if (nextAttempt >= this.policy.directTriesBeforeBackoff && this.policy.backoffMs.length > 0) {
      const idx = Math.min(nextAttempt - this.policy.directTriesBeforeBackoff, this.policy.backoffMs.length - 1);
      target = Math.max(base, this.policy.backoffMs[idx]!);
    }
    return this.applyJitter(target);
  }

  applyJitter(ms: number): number {
    const j = Math.max(0, Math.min(0.5, this.policy.jitterFraction));
    if (j === 0) return Math.max(1, Math.round(ms));
    const rand = this.policy.random ? this.policy.random() : Math.random();
    const factor = 1 + (rand * 2 - 1) * j;
    return Math.max(1, Math.round(ms * factor));
  }

  /** Clears transient per-connection RX/busy state on reconnect; keeps flood/TX budget intact across brief reconnects. */
  resetChannelState(): void {
    this.rxLog = [];
    this.lastRxByPeer.clear();
  }
}
