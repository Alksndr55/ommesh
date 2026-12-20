/**
 * Multi-part incoming message reassembly (#128), backed by Rust `meshcore-domain::multipart`
 * via WASM so Web/Desktop and Android Native share one canonical parser and grouping algorithm.
 */

import * as wasm from "@meshnet/meshcore-wasm";
import type { MessageReaction, MessageRecord } from "@meshnet/meshcore";

/** Sliding timeout after the latest received part before an incomplete group settles, ms. */
export const DEFAULT_MULTIPART_TIMEOUT_MS = 45_000;

export type AssemblyStatus = "assembling" | "incomplete" | "complete";

export interface AssembledPart {
  index: number;
  messageId: string;
  text: string;
  receivedAtMs: number;
  arrivalOrder: number;
}

export type BodyPiece =
  | { kind: "text"; text: string }
  | { kind: "gap"; from: number; to: number };

export interface AssembledGroup {
  anchorId: string;
  hiddenIds: string[];
  total: number;
  received: number;
  groupId: number | null;
  status: AssemblyStatus;
  remainingMs: number;
  present: boolean[];
  pieces: BodyPiece[];
  joinedText: string;
  parts: AssembledPart[];
  firstReceivedAtMs: number;
  lastReceivedAtMs: number;
}

export interface ParsedPart {
  index: number;
  total: number;
  groupId: number | null;
  body: string;
}

export interface FoldedMultipart {
  /** Messages to display: hidden continuation parts are folded into their anchor bubble. */
  messages: MessageRecord[];
  /** Assembled group metadata keyed by `anchorId`. */
  byAnchor: Map<string, AssembledGroup>;
  /** Maps any member part ID (anchor or hidden) to its `anchorId`. */
  anchorOf: Map<string, string>;
  /** Full underlying `MessageRecord`s in logical part order `1..=total`, keyed by `anchorId`. */
  partRecords: Map<string, MessageRecord[]>;
  /** True while at least one group is still counting down its assembly timeout. */
  hasAssembling: boolean;
}

/** Parses one message's text as a numbered multi-part chunk, or `null` if it is a regular message. */
export function parseMultipartPart(text: string): ParsedPart | null {
  return (wasm.multipartParsePart(text) as ParsedPart | null) ?? null;
}

/**
 * Folds incoming multi-part messages in `messages` into single reassembled records anchored at
 * each group's first-arrived message. Copy, reply, search, and reactions continue to operate on
 * the anchor record with the full reassembled text.
 */
export function foldMultipartMessages(
  messages: readonly MessageRecord[],
  nowMs: number,
  timeoutMs = DEFAULT_MULTIPART_TIMEOUT_MS,
): FoldedMultipart {
  const inputs = messages.map((m) => ({
    id: m.id,
    direction: m.direction,
    sender: m.sender ?? null,
    text: m.text,
    timestampSec: m.timestamp,
    receivedAtMs: m.receivedAt,
  }));

  const groups = wasm.multipartAssemble(inputs, nowMs, timeoutMs) as AssembledGroup[];
  const byAnchor = new Map<string, AssembledGroup>();
  const anchorOf = new Map<string, string>();
  const hidden = new Set<string>();
  const recordById = new Map<string, MessageRecord>();
  for (const m of messages) recordById.set(m.id, m);

  let hasAssembling = false;
  for (const g of groups) {
    byAnchor.set(g.anchorId, g);
    anchorOf.set(g.anchorId, g.anchorId);
    for (const hid of g.hiddenIds) {
      hidden.add(hid);
      anchorOf.set(hid, g.anchorId);
    }
    if (g.status === "assembling") hasAssembling = true;
  }

  const partRecords = new Map<string, MessageRecord[]>();
  const out: MessageRecord[] = [];

  for (const m of messages) {
    if (hidden.has(m.id)) continue;
    const g = byAnchor.get(m.id);
    if (!g) {
      out.push(m);
      continue;
    }

    const members: MessageRecord[] = [];
    for (const p of g.parts) {
      const rec = recordById.get(p.messageId);
      if (rec) members.push(rec);
    }
    partRecords.set(g.anchorId, members);

    // Merge reactions from any member part onto the anchor bubble without duplicating.
    let reactions = m.reactions;
    if (members.length > 1) {
      const merged: MessageReaction[] = [];
      const seen = new Set<string>();
      for (const rec of members) {
        if (!rec.reactions) continue;
        for (const r of rec.reactions) {
          const key = `${r.emoji}\0${r.by}`;
          if (seen.has(key)) continue;
          seen.add(key);
          merged.push(r);
        }
      }
      if (merged.length > 0) reactions = merged;
    }

    out.push({
      ...m,
      text: g.joinedText,
      ...(reactions ? { reactions } : {}),
    });
  }

  return { messages: out, byAnchor, anchorOf, partRecords, hasAssembling };
}

const UNREAD_MULTIPART_MERGE_WINDOW_MS = 10 * 60 * 1000;
const UNREAD_MULTIPART_MAX_LOOKBACK = 256;

/** The session counts incoming packets. Take that tail before projecting it onto chat rows. */
export function unreadBubbleIds(raw: readonly MessageRecord[], folded: FoldedMultipart, count: number): string[] {
  if (count <= 0) return [];
  const pending = new Set<string>();
  for (let i = raw.length - 1; i >= 0 && count > 0; i--) {
    const m = raw[i]!;
    if (m.direction !== "in") continue;
    pending.add(folded.anchorOf.get(m.id) ?? m.id);
    count--;
  }
  return folded.messages.filter((m) => pending.has(m.id)).map((m) => m.id);
}

/**
 * Projects a conversation's raw unread packet count onto distinct visible bubbles without
 * folding the entire history. Unloaded packets (when `rawUnreadCount` exceeds loaded incoming
 * messages) stay counted 1:1.
 */
export function countUnreadBubbles(messages: readonly MessageRecord[], rawUnreadCount: number): number {
  if (rawUnreadCount <= 1 || messages.length === 0) return Math.max(0, rawUnreadCount);

  let inCount = 0;
  let firstUnreadIdx = -1;
  let minUnreadReceivedAt = Number.POSITIVE_INFINITY;
  let mayHaveMultipart = false;
  for (let i = messages.length - 1; i >= 0; i--) {
    const m = messages[i]!;
    if (m.direction !== "in") continue;
    inCount++;
    firstUnreadIdx = i;
    if (m.receivedAt < minUnreadReceivedAt) minUnreadReceivedAt = m.receivedAt;
    if (!mayHaveMultipart && m.text.includes("/")) mayHaveMultipart = true;
    if (inCount === rawUnreadCount) break;
  }
  if (inCount <= 1 || !mayHaveMultipart) return rawUnreadCount;

  const cutoffMs = minUnreadReceivedAt - UNREAD_MULTIPART_MERGE_WINDOW_MS;
  let windowStart = firstUnreadIdx;
  let lookedBack = 0;
  while (windowStart > 0 && lookedBack < UNREAD_MULTIPART_MAX_LOOKBACK) {
    const prev = messages[windowStart - 1]!;
    if (prev.receivedAt > 0 && prev.receivedAt < cutoffMs) break;
    windowStart--;
    lookedBack++;
  }

  const folded = foldMultipartMessages(messages.slice(windowStart), 0);
  if (folded.anchorOf.size === 0) return rawUnreadCount;

  const pending = new Set<string>();
  for (let i = firstUnreadIdx; i < messages.length; i++) {
    const m = messages[i]!;
    if (m.direction === "in") {
      pending.add(folded.anchorOf.get(m.id) ?? m.id);
    }
  }
  const reduced = Math.max(0, inCount - pending.size);
  return Math.max(1, rawUnreadCount - reduced);
}
