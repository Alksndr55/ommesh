/**
 * Sensor push subscription & threshold codecs — backed by Rust `meshcore-protocol::push` via WASM.
 */

import * as wasm from "@meshnet/meshcore-wasm";
import { normalizeLppReadings, type LppReading } from "./lpp.js";

export type PushableType =
  | "temperature"
  | "humidity"
  | "barometer"
  | "voltage"
  | "current"
  | "luminosity"
  | "analogIn"
  | "altitude"
  | "power"
  | "concentration"
  | "percentage";

const THRESHOLD_SIZES: Record<PushableType, number> = {
  temperature: 4,
  humidity: 3,
  barometer: 4,
  voltage: 4,
  current: 4,
  luminosity: 4,
  analogIn: 4,
  altitude: 4,
  power: 4,
  concentration: 4,
  percentage: 3,
};

export const PUSH_THRESHOLD_BYTES = 14;
export const PUSH_MAX_SECS = 0xffff;

export interface PushThreshold {
  channel: number;
  type: PushableType;
  delta: number;
}

export function isPushable(type: string): type is PushableType {
  return type in THRESHOLD_SIZES;
}

export function thresholdBytes(type: PushableType): number {
  return THRESHOLD_SIZES[type];
}

export function readingValue(reading: LppReading): number | null {
  return wasm.readingValue(reading) ?? null;
}

export function encodeThresholds(thresholds: PushThreshold[]): Uint8Array {
  return wasm.encodeThresholds(thresholds);
}

export function subscribeRequest(tag: number, timeoutSecs: number, thresholds: PushThreshold[]): Uint8Array {
  return wasm.subscribeRequest(tag >>> 0, timeoutSecs, thresholds);
}

export function unsubscribeRequest(): Uint8Array {
  return wasm.unsubscribeRequest();
}

export function readSubscribeAnswer(data: Uint8Array): { secs: number; region: string | null } {
  return wasm.readSubscribeAnswer(data) as { secs: number; region: string | null };
}

export function readPushed(data: Uint8Array): { time: number; readings: LppReading[] } {
  const raw = wasm.readPushed(data) as { time: number; readings: unknown };
  return { time: raw.time, readings: normalizeLppReadings(raw.readings) };
}
