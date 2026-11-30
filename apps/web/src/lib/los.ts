/**
 * Line of sight between two antennas over terrain — backed by Rust `meshcore-domain::los` via WASM.
 */

import * as wasm from "@meshnet/meshcore-wasm";
import { t } from "../i18n/index.js";
import { airtimeMs } from "./composer.js";

export interface Profile {
  distanceM: number;
  elevations: number[];
}

export interface LinkRadio {
  frequencyKhz: number;
  bandwidthHz: number;
  spreadingFactor: number;
  codingRate: number;
  txPowerDbm: number;
  antennaGainDbi?: number;
  noiseFigureDb?: number;
}

export type Verdict = "clear" | "grazed" | "blocked";

export interface ProfilePoint {
  d: number;
  ground: number;
  line: number;
  fresnel: number;
  near: boolean;
}

export interface LineOfSight {
  points: ProfilePoint[];
  worst: { index: number; d: number; clearanceM: number; ratio: number };
  verdict: Verdict;
  terrainDb: number;
  freeSpaceDb: number;
  arrivesDbm: number;
  limitDbm: number;
  marginDb: number;
  bulgeM: number;
}

export function snrLimit(spreadingFactor: number): number {
  return wasm.snrLimit(spreadingFactor & 0xff);
}

export type Quality = "good" | "fair" | "weak";

export function quality(snr: number): Quality {
  return snr >= 0 ? "good" : snr >= -5 ? "fair" : "weak";
}

export function qualityWord(q: Quality): string {
  return t(`tools.quality.${q}`);
}

export function verdictWord(v: Verdict): string {
  return t(`tools.verdict.${v}`);
}

export function lineOfSight(profile: Profile, heightA: number, heightB: number, radio: LinkRadio): LineOfSight {
  const res = wasm.computeLos(profile, heightA, heightB, {
    frequencyKhz: radio.frequencyKhz,
    bandwidthHz: radio.bandwidthHz,
    spreadingFactor: radio.spreadingFactor & 0xff,
    codingRate: radio.codingRate & 0xff,
    txPowerDbm: radio.txPowerDbm,
    antennaGainDbi: radio.antennaGainDbi ?? 2,
    noiseFigureDb: radio.noiseFigureDb ?? 6,
  }) as LineOfSight | null;
  if (!res) throw new Error("a profile needs both ends");
  return res;
}

export function traceAirtimeMs(relays: number, hashSize: number, radio: Pick<LinkRadio, "spreadingFactor" | "bandwidthHz" | "codingRate">): number {
  const hashes = 2 * relays - 1;
  const payload = 9 + hashes * hashSize;
  let total = 0;
  for (let i = 0; i <= hashes; i++) total += airtimeMs(2 + i + payload, radio);
  return total;
}

export function formatSnr(snr: number): string {
  const text = Math.abs(snr).toFixed(2).replace(/0$/, "");
  return `${snr > 0 ? "+" : snr < 0 ? "−" : ""}${text}`;
}

export function formatDbm(dbm: number): string {
  return t("tools.unit.dbm", { value: `${Math.round(dbm)}`.replace("-", "−") });
}
