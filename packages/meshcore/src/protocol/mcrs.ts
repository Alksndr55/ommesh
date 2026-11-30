/**
 * The `meshcore-rs` extension protocol (`MCRS`) — backed by Rust `meshcore-protocol::mcrs` via WASM.
 */

import * as wasm from "@meshnet/meshcore-wasm";
import { unixNow } from "./bytes.js";

/** Highest `MCRS` extension protocol version this client understands. */
export const MCRS_VERSION = 3;

/** Vendor opcode shared by companion frames (`Cmd.Mcrs` / `Resp.Mcrs`) and LoRa binary requests (`ReqType.Mcrs`). */
export const MCRS_OPCODE = 0x70;

/** Unprompted push opcode (`0xE0`) from a `meshcore-rs` companion. */
export const MCRS_PUSH_OPCODE = 0xe0;

/** Maximum binary payload size of an MCRS v2 peer datagram (`TXT_TYPE_PEER_DATA`). */
export const MAX_PEER_DATA_LEN = 150;

export const McrsSub = {
  Info: 0x00,
  SendPeerData: 0x01,
  SyncPeerData: 0x02,
  PeerDataWaiting: 0x03,
  AclPage: 0x04,
} as const;

export const McrsCap = {
  Screen: 1 << 0,
  Led: 1 << 1,
  Buzzer: 1 << 2,
  Gps: 1 << 3,
  Wifi: 1 << 4,
  FemLna: 1 << 5,
  AdcMult: 1 << 6,
  Ota: 1 << 7,
  Rollback: 1 << 8,
  TimeSync: 1 << 9,
  Sensors: 1 << 10,
  Room: 1 << 11,
  BleOta: 1 << 12,
  WifiOta: 1 << 13,
  Powersaving: 1 << 14,
  Mqtt: 1 << 15,
  PeerData: 1 << 16,
  AclPages: 1 << 17,
} as const;

export const McrsBoard = {
  HeltecV4: 1,
  HeltecV3: 2,
  XiaoC6: 3,
  TEcho: 4,
  ProMicro: 5,
  HeltecPaper: 6,
  HeltecT114: 7,
  T3S3: 8,
  HeltecT096: 9,
  HeltecMeshPocket: 10,
} as const;

export const McrsRole = {
  Repeater: 1,
  Companion: 2,
} as const;

export interface McrsInfo {
  version: number;
  board: number;
  role: number;
  counter: number;
  caps: number;
  productVersion: string;
}

export function isMeshCoreRsVersion(firmwareVersion: string | null | undefined): boolean {
  return wasm.isMeshcoreRsVersion(firmwareVersion ?? undefined);
}

export function hasMcrsVersion(info: McrsInfo | null | undefined, minVersion = 1): boolean {
  return wasm.hasMcrsVersion(info ?? null, minVersion);
}

export function hasMcrsCap(info: McrsInfo | null | undefined, mask: number): boolean {
  return wasm.hasMcrsCap(info ?? null, mask >>> 0);
}

export function mcrsBoardName(board: number): string | null {
  return wasm.mcrsBoardName(board & 0xff) ?? null;
}

export function mcrsRoleName(role: number): string | null {
  return wasm.mcrsRoleName(role & 0xff) ?? null;
}

export function readMcrsInfo(data: Uint8Array): McrsInfo | null {
  return (wasm.readMcrsInfo(data) as McrsInfo | null) ?? null;
}

export interface PeerDataSent {
  flood: boolean;
  ackTag: number;
  estTimeoutMs: number;
}

export interface PeerDataFrame {
  snr: number;
  senderPrefix: Uint8Array;
  hops: number | null;
  timestamp: number;
  appId: number;
  payload: Uint8Array;
}

export function encodeSendPeerDataBody(
  recipientPrefix: Uint8Array,
  appId: number,
  payload: Uint8Array,
  options: { attempt?: number; timestamp?: number } = {},
): Uint8Array {
  if (!Number.isInteger(appId) || appId <= 0 || appId > 0xffff) {
    throw new Error(`appId must be 1..65535, got ${appId}`);
  }
  return wasm.encodeSendPeerDataBody(
    recipientPrefix,
    appId,
    payload,
    (options.attempt ?? 0) & 0xff,
    (options.timestamp ?? unixNow()) >>> 0,
  );
}

export function readPeerDataSent(data: Uint8Array): PeerDataSent | null {
  return (wasm.readPeerDataSent(data) as PeerDataSent | null) ?? null;
}

export function readPeerDataFrame(data: Uint8Array): PeerDataFrame | null {
  const raw = wasm.readPeerDataFrame(data) as PeerDataFrame | null;
  if (!raw) return null;
  return {
    ...raw,
    senderPrefix: raw.senderPrefix instanceof Uint8Array ? raw.senderPrefix : new Uint8Array(raw.senderPrefix as unknown as number[]),
    payload: raw.payload instanceof Uint8Array ? raw.payload : new Uint8Array(raw.payload as unknown as number[]),
  };
}
