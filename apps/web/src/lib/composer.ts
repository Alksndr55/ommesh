/**
 * Message composer byte costs, AES-16 blocks, LoRa airtime, reply quotes,
 * multi-part splitting, and transliteration — backed by Rust `meshcore-domain::composer` via WASM.
 */

import * as wasm from "@meshnet/meshcore-wasm";
import { t } from "../i18n/index.js";
import type { FormatKind, FormatRun } from "./textFormat.js";

const encoder = new TextEncoder();
const bytes = (text: string) => encoder.encode(text).length;

export const BLOCK = 16;
const STAMP = 5;

export interface RadioShape {
  spreadingFactor: number;
  bandwidthHz: number;
  codingRate: number;
}

export function airtimeMs(size: number, radio: RadioShape): number {
  return wasm.composerAirtimeMs(size, radio);
}

export function headerBytes(kind: "direct" | "channel", pathBytes = 0): number {
  return wasm.composerHeaderBytes(kind, pathBytes);
}

export function pathBytes(outPathLen: number): number {
  return wasm.composerPathBytes(outPathLen & 0xff);
}

export interface Cost {
  typed: number;
  used: number;
  prefix: number;
  budget: number;
  over: number;
  plain: number;
  blocks: number;
  packet: number;
  airMs: number | null;
}

export function costOf(
  text: string,
  options: { pack: (text: string) => string; prefix: string; ceiling: number; header: number; radio: RadioShape | null },
): Cost {
  const typed = bytes(text);
  const packed = options.pack(text);
  // Reuse Rust composerCostOf with pack_on=false on the already-packed text so arbitrary JS `pack` callbacks stay supported.
  const c = wasm.composerCostOf(packed, false, false, false, options.prefix, options.ceiling, options.header, options.radio ?? null) as Cost;
  return { ...c, typed };
}

export function ceilingOf(kind: "direct" | "room" | "channel"): number {
  return wasm.composerCeilingOf(kind);
}

export function blockEdges(ceiling: number): number[] {
  return Array.from(wasm.composerBlockEdges(ceiling));
}

export interface Segment {
  text: string;
  mention: boolean;
  over: boolean;
  swapped: boolean;
}

export const MENTION = /@\[([^\]\n]{1,32})\]/g;

export function segments(text: string, pack: (text: string) => string, budget: number, swapped?: (c: string) => boolean): Segment[] {
  const mentions: [number, number][] = [];
  for (const m of text.matchAll(MENTION)) mentions.push([m.index ?? 0, (m.index ?? 0) + m[0].length]);
  const out: Segment[] = [];
  let used = 0;
  let at = 0;
  for (const c of text) {
    const mention = mentions.some(([a, b]) => at >= a && at < b);
    used += bytes(mention ? c : pack(c));
    const over = used > budget;
    const marked = !mention && !over && (swapped?.(c) ?? false);
    const last = out[out.length - 1];
    if (last && last.mention === mention && last.over === over && last.swapped === marked) last.text += c;
    else out.push({ text: c, mention, over, swapped: marked });
    at += c.length;
  }
  return out;
}

export interface FormattedSegment extends Segment {
  marker: boolean;
  kinds: readonly FormatKind[];
}

export function withFormat(segs: readonly Segment[], runs: readonly FormatRun[]): FormattedSegment[] {
  return wasm.composerWithFormat(segs, runs) as FormattedSegment[];
}

export function mentionQuery(value: string, caret: number): { start: number; query: string } | null {
  return (wasm.composerMentionQueryUtf16(value, caret) as { start: number; query: string } | null) ?? null;
}

export function mentionOf(name: string): string {
  return wasm.composerMentionOf(name);
}

export const QUOTE_CUT = "...";

export function quoteHeadLength(text: string): number {
  return wasm.composerQuoteHeadLengthUtf16(text);
}

export function quoteSource(text: string): string {
  return wasm.composerQuoteSource(text, t("chats.place.preview"));
}

export function quoteOf(text: string, later: readonly string[] = []): string {
  return wasm.composerQuoteOf(text, later, t("chats.place.preview"));
}

export function splitParts(text: string, budget: number): string[] {
  return wasm.composerSplitParts(text, budget) as string[];
}

let splitGroupSeq = 0;

/** Next rolling 2-bit group ID (`0..3`) for separating interleaved split messages (#128). */
export function nextSplitGroupId(): number {
  const id = splitGroupSeq & 3;
  splitGroupSeq = (splitGroupSeq + 1) & 3;
  return id;
}

/** Splits `text` into parts fitting `budget`, attaching an invisible 3-byte group marker when `groupId` is set. */
export function splitPartsGrouped(text: string, budget: number, groupId?: number): string[] {
  return wasm.composerSplitPartsGrouped(text, budget, groupId ?? null) as string[];
}

export function translit(text: string): string {
  return wasm.composerTranslit(text);
}

export function hasCyrillic(text: string): boolean {
  return wasm.composerHasCyrillic(text);
}

void STAMP;
