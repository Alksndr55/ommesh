/**
 * Byte-stream framing of the USB serial / TCP link — backed by Rust `meshcore-protocol::framing` via WASM.
 */

import * as wasm from "@meshnet/meshcore-wasm";

export function frameForStream(payload: Uint8Array): Uint8Array {
  return wasm.frameForStream(payload);
}

export class StreamFrameDecoder {
  private readonly inner = new wasm.WasmStreamFrameDecoder();

  /** Feeds a chunk and returns every complete frame it finished. */
  push(chunk: Uint8Array, now = Date.now()): Uint8Array[] {
    const raw = this.inner.push(chunk, now) as number[][];
    return raw.map((f) => (f instanceof Uint8Array ? f : new Uint8Array(f)));
  }

  reset(): void {
    this.inner.reset();
  }
}
