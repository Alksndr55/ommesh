/**
 * Decoding every frame the companion firmware writes — backed by Rust `meshcore-protocol::frames` via WASM.
 */

import * as wasm from "@meshnet/meshcore-wasm";
import { PUB_KEY_PREFIX_SIZE } from "./codes.js";
import { normalizeLppReadings, type LppReading } from "./lpp.js";
import type { PeerSide } from "./peer.js";

export interface Contact {
  publicKey: Uint8Array;
  type: number;
  flags: number;
  outPathLen: number;
  outPath: Uint8Array;
  name: string;
  lastAdvert: number;
  lat: number;
  lon: number;
  lastMod: number;
}

export interface SelfInfo {
  advType: number;
  txPower: number;
  maxTxPower: number;
  publicKey: Uint8Array;
  lat: number;
  lon: number;
  multiAcks: number;
  advertLocPolicy: number;
  telemetryModeBase: number;
  telemetryModeLocation: number;
  telemetryModeEnvironment: number;
  manualAddContacts: number;
  frequencyKhz: number;
  bandwidthHz: number;
  spreadingFactor: number;
  codingRate: number;
  name: string;
}

export interface DeviceInfo {
  firmwareVerCode: number;
  maxContacts: number;
  maxChannels: number;
  blePin: number;
  buildDate: string;
  manufacturer: string;
  firmwareVersion: string;
  repeatEnabled: boolean | null;
  pathHashMode: number | null;
}

export interface NodeStats {
  batteryMv: number;
  txQueueLen: number;
  noiseFloor: number;
  lastRssi: number;
  packetsRecv: number;
  packetsSent: number;
  airTimeSecs: number;
  upTimeSecs: number;
  sentFlood: number;
  sentDirect: number;
  recvFlood: number;
  recvDirect: number;
  errEvents: number;
  lastSnr: number;
  directDups: number;
  floodDups: number;
  rxAirTimeSecs: number | null;
  recvErrors: number | null;
  posted: number | null;
  postPushes: number | null;
}

export interface Neighbour {
  prefix: Uint8Array;
  heardSecsAgo: number;
  snr: number;
}

export interface AccessEntry {
  prefix: Uint8Array;
  permissions: number;
}

export interface SeriesSummary {
  channel: number;
  lppType: number;
  min: number;
  max: number;
  avg: number;
}

export type ResponseFrame =
  | { kind: "ok" }
  | { kind: "err"; code: number }
  | { kind: "contactsStart"; count: number }
  | { kind: "contact"; contact: Contact }
  | { kind: "endOfContacts"; mostRecentLastMod: number }
  | { kind: "selfInfo"; info: SelfInfo }
  | { kind: "sent"; flood: boolean; ackTag: number; estTimeoutMs: number }
  | {
      kind: "contactMessage";
      snr: number | null;
      senderPrefix: Uint8Array;
      pathLen: number | null;
      txtType: number;
      timestamp: number;
      signerPrefix: Uint8Array | null;
      text: string;
    }
  | {
      kind: "channelMessage";
      snr: number | null;
      channelIndex: number;
      pathLen: number | null;
      txtType: number;
      timestamp: number;
      text: string;
    }
  | {
      kind: "channelData";
      snr: number;
      channelIndex: number;
      pathLen: number | null;
      dataType: number;
      data: Uint8Array;
    }
  | { kind: "currTime"; time: number }
  | { kind: "noMoreMessages" }
  | { kind: "exportContact"; advert: Uint8Array }
  | { kind: "battAndStorage"; batteryMv: number; storageUsedKb: number; storageTotalKb: number }
  | { kind: "deviceInfo"; info: DeviceInfo }
  | { kind: "privateKey"; key: Uint8Array }
  | { kind: "disabled" }
  | { kind: "channelInfo"; index: number; name: string; secret: Uint8Array }
  | { kind: "signStart"; maxLength: number }
  | { kind: "signature"; signature: Uint8Array }
  | { kind: "customVars"; vars: Record<string, string> }
  | { kind: "advertPath"; receivedAt: number; pathLen: number; path: Uint8Array }
  | { kind: "tuningParams"; rxDelayBase: number; airtimeFactor: number }
  | { kind: "statsCore"; batteryMv: number; uptimeSecs: number; errFlags: number; queueLen: number }
  | {
      kind: "statsRadio";
      noiseFloor: number;
      lastRssi: number;
      lastSnr: number;
      txAirSecs: number;
      rxAirSecs: number;
    }
  | {
      kind: "statsPackets";
      recv: number;
      sent: number;
      sentFlood: number;
      sentDirect: number;
      recvFlood: number;
      recvDirect: number;
      recvErrors: number;
    }
  | { kind: "autoAddConfig"; config: number; maxHops: number }
  | { kind: "allowedRepeatFreq"; ranges: { lowerKhz: number; upperKhz: number }[] }
  | { kind: "defaultFloodScope"; name: string | null; key: Uint8Array | null }
  | { kind: "cliReply"; text: string }
  | { kind: "mcrs"; sub: number; payload: Uint8Array };

export type PushFrame =
  | { kind: "advert"; publicKey: Uint8Array }
  | { kind: "pathUpdated"; publicKey: Uint8Array }
  | { kind: "sendConfirmed"; ackTag: number; roundTripMs: number }
  | { kind: "msgWaiting" }
  | { kind: "rawData"; snr: number; rssi: number; payload: Uint8Array }
  | {
      kind: "loginSuccess";
      adminFlag: number;
      prefix: Uint8Array;
      serverTime: number | null;
      permissions: number | null;
      firmwareLevel: number | null;
    }
  | { kind: "loginFail"; prefix: Uint8Array }
  | { kind: "statusResponse"; prefix: Uint8Array; raw: Uint8Array }
  | { kind: "logRxData"; snr: number; rssi: number; raw: Uint8Array }
  | {
      kind: "traceData";
      flags: number;
      tag: number;
      auth: number;
      hashes: Uint8Array;
      snrs: number[];
    }
  | { kind: "newAdvert"; contact: Contact }
  | { kind: "telemetryResponse"; prefix: Uint8Array; readings: LppReading[]; raw: Uint8Array }
  | { kind: "binaryResponse"; tag: number; data: Uint8Array }
  | {
      kind: "pathDiscoveryResponse";
      prefix: Uint8Array;
      outPathLen: number;
      outPath: Uint8Array;
      inPathLen: number;
      inPath: Uint8Array;
    }
  | { kind: "controlData"; snr: number; rssi: number; pathLen: number; payload: Uint8Array }
  | { kind: "contactDeleted"; publicKey: Uint8Array }
  | { kind: "contactsFull" }
  | { kind: "mcrsPush"; sub: number; payload: Uint8Array }
  | { kind: "mirror"; command: Uint8Array; answer: Uint8Array }
  | { kind: "peerHello"; version: number; side: PeerSide }
  | { kind: "peerEntry"; key: string; value: Uint8Array };

export type Frame = ResponseFrame | PushFrame | { kind: "unknown"; code: number; raw: Uint8Array };
export type FrameKind = Frame["kind"];

export const PUSH_KINDS: ReadonlySet<FrameKind> = new Set<FrameKind>([
  "advert",
  "pathUpdated",
  "sendConfirmed",
  "msgWaiting",
  "rawData",
  "loginSuccess",
  "loginFail",
  "statusResponse",
  "logRxData",
  "traceData",
  "newAdvert",
  "telemetryResponse",
  "binaryResponse",
  "pathDiscoveryResponse",
  "controlData",
  "contactDeleted",
  "contactsFull",
  "mcrsPush",
  "mirror",
  "peerHello",
  "peerEntry",
]);

export function isPushFrame(frame: Frame): frame is PushFrame {
  return PUSH_KINDS.has(frame.kind);
}

function u8(v: unknown): Uint8Array {
  return v instanceof Uint8Array ? v : new Uint8Array(v as number[]);
}

function u8Opt(v: unknown): Uint8Array | null {
  return v == null ? null : u8(v);
}

function normContact(c: Contact): Contact {
  c.publicKey = u8(c.publicKey);
  c.outPath = u8(c.outPath);
  return c;
}

function normFrame(f: Frame): Frame {
  switch (f.kind) {
    case "contact":
    case "newAdvert":
      normContact(f.contact);
      break;
    case "selfInfo":
      f.info.publicKey = u8(f.info.publicKey);
      break;
    case "contactMessage":
      f.senderPrefix = u8(f.senderPrefix);
      f.signerPrefix = u8Opt(f.signerPrefix);
      break;
    case "channelData":
      f.data = u8(f.data);
      break;
    case "exportContact":
      f.advert = u8(f.advert);
      break;
    case "privateKey":
      f.key = u8(f.key);
      break;
    case "channelInfo":
      f.secret = u8(f.secret);
      break;
    case "signature":
      f.signature = u8(f.signature);
      break;
    case "advertPath":
      f.path = u8(f.path);
      break;
    case "defaultFloodScope":
      f.key = u8Opt(f.key);
      break;
    case "mcrs":
    case "mcrsPush":
    case "rawData":
    case "controlData":
      f.payload = u8(f.payload);
      break;
    case "advert":
    case "pathUpdated":
    case "contactDeleted":
      f.publicKey = u8(f.publicKey);
      break;
    case "loginSuccess":
    case "loginFail":
      f.prefix = u8(f.prefix);
      break;
    case "statusResponse":
      f.prefix = u8(f.prefix);
      f.raw = u8(f.raw);
      break;
    case "logRxData":
    case "unknown":
      f.raw = u8(f.raw);
      break;
    case "traceData":
      f.hashes = u8(f.hashes);
      break;
    case "telemetryResponse":
      f.prefix = u8(f.prefix);
      f.raw = u8(f.raw);
      f.readings = normalizeLppReadings(f.readings);
      break;
    case "binaryResponse":
      f.data = u8(f.data);
      break;
    case "pathDiscoveryResponse":
      f.prefix = u8(f.prefix);
      f.outPath = u8(f.outPath);
      f.inPath = u8(f.inPath);
      break;
    case "mirror":
      f.command = u8(f.command);
      f.answer = u8(f.answer);
      break;
    case "peerEntry":
      f.value = u8(f.value);
      break;
  }
  return f;
}

export function readNodeStats(bytes: Uint8Array, kind: "repeater" | "room"): NodeStats | null {
  return (wasm.readNodeStats(bytes, kind === "room") as NodeStats | null) ?? null;
}

export function readNeighbours(bytes: Uint8Array, prefixLength = PUB_KEY_PREFIX_SIZE): { total: number; neighbours: Neighbour[] } {
  const page = wasm.readNeighbours(bytes, prefixLength) as { total: number; neighbours: Neighbour[] };
  for (const n of page.neighbours) n.prefix = u8(n.prefix);
  return page;
}

export function readAccessList(bytes: Uint8Array): AccessEntry[] {
  const entries = wasm.readAccessList(bytes) as AccessEntry[];
  for (const e of entries) e.prefix = u8(e.prefix);
  return entries;
}

export function readOwnerInfo(bytes: Uint8Array): { firmware: string; name: string; owner: string } {
  return wasm.readOwnerInfo(bytes) as { firmware: string; name: string; owner: string };
}

export function readAvgMinMax(bytes: Uint8Array): { time: number; series: SeriesSummary[] } {
  return wasm.readAvgMinMax(bytes) as { time: number; series: SeriesSummary[] };
}

export function decodeFrame(bytes: Uint8Array): Frame {
  return normFrame(wasm.decodeFrame(bytes) as Frame);
}
