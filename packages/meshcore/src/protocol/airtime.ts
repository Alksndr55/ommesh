/**
 * LoRa airtime & request/trace timeout budgets — backed by Rust `meshcore-protocol::airtime` via WASM.
 */

import * as wasm from "@meshnet/meshcore-wasm";

export interface AirtimeRadio {
  bandwidthHz: number;
  spreadingFactor: number;
  /** The denominator of the coding rate: 5 for 4/5 up to 8 for 4/8. */
  codingRate: number;
}

/** Time on air of a packet of `bytes`, ms. */
export function loraAirtimeMs(bytes: number, radio: AirtimeRadio): number {
  return wasm.loraAirtimeMs(bytes, radio);
}

/** Longest a trace through `hops` hashes of `hashSize` bytes should take to come back, ms. */
export function traceBudgetMs(hops: number, hashSize: number, radio: AirtimeRadio): number {
  return wasm.traceBudgetMs(hops, hashSize, radio);
}

/** A datagram's payload for `plain` bytes: two one-byte hashes and a MAC, then 16-byte blocks. */
export function sealedBytes(plain: number): number {
  return wasm.sealedBytes(plain);
}

/** How a request goes to a node: through how many relays, the bytes of each hash, and whether as a flood. */
export interface ReplyWay {
  hops: number;
  hashSize: number;
  flood: boolean;
}

/** What a request and its answer carry: the request's payload as sent, the answer before it is sealed, and how long the node holds it. */
export interface ReplySize {
  askBytes: number;
  answerBytes: number;
  holdMs: number;
}

/** The longest a node should take to answer a request, ms. */
export function replyBudgetMs(way: ReplyWay, size: ReplySize, radio: AirtimeRadio): number {
  return wasm.replyBudgetMs(way, size, radio);
}

/** How long a repeater's neighbours take to answer `discover.neighbors`, ms. */
export function neighbourSearchMs(radio: AirtimeRadio): number {
  return wasm.neighbourSearchMs(radio);
}
