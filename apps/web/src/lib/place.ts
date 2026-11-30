/**
 * Geographic places in MeshCore messages (`geo:`, `m:`, `[WAY]`, `[LOC]`, map URLs)
 * — backed by Rust `meshcore-domain::place` via WASM.
 */

import * as wasm from "@meshnet/meshcore-wasm";
import { t } from "../i18n/index.js";

export interface Place {
  lat: number;
  lon: number;
  u: number | null;
  rough: boolean;
  label: string;
}

export interface FoundPlace {
  start: number;
  end: number;
  place: Place;
}

export const ROUGH_M = 1000;

const NUM = String.raw`-?\d{1,3}(?:\.\d+)?`;
const WHOLE = String.raw`(?!\d|\.\d|\.\.|…)`;
export const PLACE_SOURCE = String.raw`geo:${NUM},${NUM}${WHOLE}(?:;[A-Za-z-]+=[^;\s]*)*|\bm:${NUM},${NUM}\|[^|\n]*\|[A-Za-z]+|\[(?:WAY|LOC)\]${NUM},${NUM}${WHOLE}`;

export function placeOfMark(mark: string): Place | null {
  return (wasm.placeOfMark(mark) as Place | null) ?? null;
}

export function findPlaces(text: string): FoundPlace[] {
  return wasm.findPlacesUtf16(text) as FoundPlace[];
}

export function placeMessage(text: string, from = 0): { place: Place; caption: string } | null {
  return (wasm.placeMessage(text, from) as { place: Place; caption: string } | null) ?? null;
}

export function textWithPlaces(text: string): string {
  return wasm.textWithPlaces(text, t("chats.place.preview"));
}

export function roughPoint(lat: number, lon: number): { lat: number; lon: number } {
  return wasm.roughPoint(lat, lon) as { lat: number; lon: number };
}

export function placeText(lat: number, lon: number, rough: boolean, accuracy: number | null = null): string {
  return wasm.placeText(lat, lon, rough, accuracy ?? undefined);
}

export function pointFromText(text: string): { lat: number; lon: number } | null {
  return (wasm.pointFromText(text) as { lat: number; lon: number } | null) ?? null;
}

export function tileMetresPerPixel(lat: number, zoom: number): number {
  return wasm.tileMetresPerPixel(lat, zoom);
}

export function zoomToFit(lat: number, metres: number, px: number): number {
  return wasm.zoomToFit(lat, metres, px);
}
