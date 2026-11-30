/**
 * Flood-scope regions — backed by Rust `meshcore-protocol::region` via WASM.
 */

import * as wasm from "@meshnet/meshcore-wasm";

export const REGION_NAME_MAX = 30;
export const UNSCOPED = "*";

export function regionName(text: string): string | null {
  return wasm.regionName(text) ?? null;
}

export async function regionKey(name: string): Promise<Uint8Array> {
  return wasm.regionKey(name);
}

export function regionsRequest(): Uint8Array {
  return wasm.regionsRequest();
}

export function readRegionList(data: Uint8Array): string[] {
  return wasm.readRegionList(data) as string[];
}
