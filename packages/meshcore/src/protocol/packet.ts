/**
 * Raw LoRa packet and advert decoding — backed by Rust `meshcore-protocol::packet` via WASM.
 */

import * as wasm from "@meshnet/meshcore-wasm";

export const RouteType = {
  TransportFlood: 0,
  Flood: 1,
  Direct: 2,
  TransportDirect: 3,
} as const;

export const PayloadType = {
  Req: 0,
  Response: 1,
  TxtMsg: 2,
  Ack: 3,
  Advert: 4,
  GroupText: 5,
  GroupData: 6,
  AnonReq: 7,
  Path: 8,
  Trace: 9,
  Multipart: 10,
  Control: 11,
  RawCustom: 15,
} as const;

export interface RawPacket {
  header: number;
  routeType: number;
  payloadType: number;
  payloadVersion: number;
  flood: boolean;
  transportCodes: [number, number] | null;
  path: string[];
  payload: Uint8Array;
}

export function parseRawPacket(raw: Uint8Array): RawPacket | null {
  const pkt = wasm.parseRawPacket(raw) as RawPacket | null;
  if (!pkt) return null;
  return {
    ...pkt,
    payload: pkt.payload instanceof Uint8Array ? pkt.payload : new Uint8Array(pkt.payload as unknown as number[]),
  };
}

export interface Advert {
  key: string;
  timestamp: number;
  type: number;
  name: string;
  lat: number | null;
  lon: number | null;
}

export function parseAdvert(payload: Uint8Array): Advert | null {
  return (wasm.parseAdvert(payload) as Advert | null) ?? null;
}
