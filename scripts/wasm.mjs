#!/usr/bin/env node
/**
 * Builds `crates/meshcore-wasm` for `wasm32-unknown-unknown` and generates
 * ESM + TypeScript bindings into `packages/meshcore-wasm/pkg` (gitignored).
 *
 * Set `MESHCORE_WASM_PREBUILT=1` (used in CI downstream jobs that download
 * the `meshcore-wasm-pkg` artifact) to reuse an existing generated `pkg/`.
 */
import { execFileSync } from "node:child_process";
import { existsSync, mkdirSync, statSync } from "node:fs";
import { dirname, resolve } from "node:path";
import { fileURLToPath } from "node:url";

const root = resolve(dirname(fileURLToPath(import.meta.url)), "..");
const cratesManifest = resolve(root, "crates/Cargo.toml");
const wasmIn = resolve(root, "crates/target/wasm32-unknown-unknown/wasm-release/meshcore_wasm.wasm");
const outDir = resolve(root, "packages/meshcore-wasm/pkg");
const wasmOut = resolve(outDir, "meshcore_wasm_bg.wasm");
const jsOut = resolve(outDir, "meshcore_wasm.js");

if (process.env.MESHCORE_WASM_PREBUILT === "1" && existsSync(wasmOut) && existsSync(jsOut)) {
  const kb = (statSync(wasmOut).size / 1024).toFixed(1);
  console.log(`[meshcore-wasm] using prebuilt (${kb} KiB) -> packages/meshcore-wasm/pkg`);
  process.exit(0);
}

function run(cmd, args) {
  execFileSync(cmd, args, { cwd: root, stdio: "inherit" });
}

run("cargo", [
  "build",
  "--manifest-path",
  cratesManifest,
  "-p",
  "meshcore-wasm",
  "--target",
  "wasm32-unknown-unknown",
  "--profile",
  "wasm-release",
]);

mkdirSync(outDir, { recursive: true });

const needsBindgen =
  !existsSync(wasmOut) ||
  !existsSync(jsOut) ||
  statSync(wasmIn).mtimeMs > statSync(wasmOut).mtimeMs;

if (needsBindgen) {
  run("wasm-bindgen", [
    "--target",
    "web",
    "--out-dir",
    outDir,
    wasmIn,
  ]);
}

const kb = (statSync(wasmOut).size / 1024).toFixed(1);
console.log(`[meshcore-wasm] ready (${kb} KiB) -> packages/meshcore-wasm/pkg`);
