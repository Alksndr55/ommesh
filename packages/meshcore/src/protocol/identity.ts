/**
 * Radio ed25519 identity key derivation, signing, and validation — backed by Rust
 * `meshcore-protocol::identity` via WASM.
 */

import * as wasm from "@meshnet/meshcore-wasm";

/** The public key of a 64-byte MeshCore private key. */
export function publicKeyOf(privateKey: Uint8Array): Uint8Array {
  return wasm.publicKeyOf(privateKey);
}

/** Signature of `message` with a 64-byte MeshCore private key (`ed25519_sign`). */
export async function signWith(privateKey: Uint8Array, message: Uint8Array): Promise<Uint8Array> {
  return wasm.signWith(privateKey, message);
}

/** Whether the radio would reject this private key (`"shape"` | `"prefix"` | `null`). */
export function privateKeyFault(privateKey: Uint8Array): "shape" | "prefix" | null {
  return (wasm.privateKeyFault(privateKey) as "shape" | "prefix" | undefined) ?? null;
}
