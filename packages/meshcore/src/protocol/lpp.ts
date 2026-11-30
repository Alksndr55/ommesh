/**
 * Cayenne Low Power Payload (LPP) decoder — backed by Rust `meshcore-protocol::lpp` via WASM.
 */

import * as wasm from "@meshnet/meshcore-wasm";

export type LppReading =
  | { channel: number; type: "digitalIn"; value: number }
  | { channel: number; type: "digitalOut"; value: number }
  | { channel: number; type: "analogIn"; value: number }
  | { channel: number; type: "analogOut"; value: number }
  | { channel: number; type: "genericSensor"; value: number }
  | { channel: number; type: "luminosity"; lux: number }
  | { channel: number; type: "presence"; value: number }
  | { channel: number; type: "temperature"; celsius: number }
  | { channel: number; type: "humidity"; percent: number }
  | { channel: number; type: "accelerometer"; x: number; y: number; z: number }
  | { channel: number; type: "barometer"; hpa: number }
  | { channel: number; type: "voltage"; volts: number }
  | { channel: number; type: "current"; amps: number }
  | { channel: number; type: "frequency"; hz: number }
  | { channel: number; type: "percentage"; percent: number }
  | { channel: number; type: "altitude"; meters: number }
  | { channel: number; type: "concentration"; ppm: number }
  | { channel: number; type: "power"; watts: number }
  | { channel: number; type: "distance"; meters: number }
  | { channel: number; type: "energy"; kwh: number }
  | { channel: number; type: "direction"; degrees: number }
  | { channel: number; type: "unixTime"; seconds: number }
  | { channel: number; type: "gyrometer"; x: number; y: number; z: number }
  | { channel: number; type: "colour"; r: number; g: number; b: number }
  | { channel: number; type: "gps"; lat: number; lon: number; alt: number }
  | { channel: number; type: "switch"; value: number }
  | { channel: number; type: "unknown"; code: number; rest: Uint8Array };

/** The channel the firmware reports its own battery and MCU on. */
export const LPP_CHANNEL_SELF = 1;

export function normalizeLppReadings(raw: unknown): LppReading[] {
  const list = raw as LppReading[];
  for (const r of list) {
    if (r.type === "unknown" && !(r.rest instanceof Uint8Array)) {
      r.rest = new Uint8Array(r.rest as unknown as number[]);
    }
  }
  return list;
}

export function decodeLpp(bytes: Uint8Array): LppReading[] {
  return normalizeLppReadings(wasm.decodeLpp(bytes));
}

/** The name `decodeLpp` gives a type code, or `unknown`. */
export function lppTypeName(code: number): LppReading["type"] {
  return wasm.lppTypeName(code & 0xff) as LppReading["type"];
}
