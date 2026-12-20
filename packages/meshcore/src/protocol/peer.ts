/**
 * Peer-to-peer relay frames between apps sharing one radio — backed by Rust `meshcore-protocol::peer` via WASM.
 */

import * as wasm from "@meshnet/meshcore-wasm";

export const PEER_HELLO = 0;
export const PEER_ENTRY = 1;
export const PEER_KEEP = 2;
export const PEER_SAVED = 3;
export const KEEP_MIRRORS = 1;
export const KEEP_VERSION = 2;
/** First phone relay that can route a tracked text's standard OK/SENT reply. */
export const TX_QUEUE_RELAY_VERSION = 3;

export function peerKeep(): Uint8Array {
  return wasm.peerKeep();
}

export function peerSaved(n: number, m = 0): Uint8Array {
  return wasm.peerSaved(n >>> 0, m >>> 0);
}

export type PeerSide = "phone" | "computer";

export const READ_MARK_PREFIX = "r:";
export const SETTING_PREFIX = "s:";

export function peerEntry(key: string, value: Uint8Array): Uint8Array {
  return wasm.peerEntry(key, value);
}

export interface ReadMark {
  timestamp: number;
  hash: number;
}

export function readMarkValue(mark: ReadMark): Uint8Array {
  return wasm.readMarkValue(mark.timestamp >>> 0, mark.hash >>> 0);
}

export function readMarkOf(value: Uint8Array): ReadMark | null {
  return (wasm.readMarkOf(value) as ReadMark | null) ?? null;
}

/** FNV-1a over the text as UTF-8. */
export function textHash(text: string): number {
  return wasm.textHash(text) >>> 0;
}
