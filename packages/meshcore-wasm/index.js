import init, { initSync } from "./pkg/meshcore_wasm.js";

if (typeof process !== "undefined" && process.versions?.node) {
  const fsMod = "node:fs";
  const { readFileSync } = await import(/* @vite-ignore */ fsMod);
  const wasmBytes = readFileSync(new URL("./pkg/meshcore_wasm_bg.wasm", import.meta.url));
  initSync({ module: wasmBytes });
} else {
  const wasmUrl = new URL("./pkg/meshcore_wasm_bg.wasm", import.meta.url);
  try {
    await init({ module_or_path: wasmUrl });
  } catch {
    // Capacitor iOS (`capacitor://localhost`) and some custom WebView URL schemes
    // can reject `WebAssembly.instantiateStreaming` even when the asset is reachable.
    const resp = await fetch(wasmUrl);
    if (!resp.ok) {
      throw new Error(`failed to fetch meshcore-wasm: ${resp.status} ${resp.statusText}`);
    }
    await init({ module_or_path: await resp.arrayBuffer() });
  }
}

export * from "./pkg/meshcore_wasm.js";
