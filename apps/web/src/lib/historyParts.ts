/**
 * A radio's history as the storage keeps it: a head with all but the messages,
 * and the messages in parts of `PART` in their order. Saved whole, the history
 * (megabytes, nearly all of it messages) was written again on every change: on
 * an iPhone that came to gigabytes a day, and the web view's storage process ran
 * out of memory on it and took the database down with it. Now a save writes
 * only the parts that changed, which is mostly the last one.
 *
 * Pure, so it is testable without a database: `storage.ts` turns the plan into
 * records. Chunk hashing and differential planning run in `@meshnet/meshcore-wasm`.
 */

import type { MessageRecord, PersistedState } from "@meshnet/meshcore";
import { assemblePartIndices, computePartHashes, hashBytes64, historyPartSize, planChunkedSave } from "@meshnet/meshcore-wasm";

/** Messages per part: some 100 KB of them. */
export const PART = historyPartSize();

/** Hash of an empty chunk in `computePartHashes`'s length-prefixed FNV-1a domain (`0u64` LE). */
const EMPTY_PART_HASH = hashBytes64(new Uint8Array(8));

export type Head = Omit<PersistedState, "messages"> & { parts: number };

/** What was last written for a radio, to tell what changed since. */
export interface Layout {
  head: Head;
  parts: MessageRecord[][];
  headJson: string;
  partHashes: string[];
}

export interface SavePlan {
  /** Null when the head is as written. */
  head: Head | null;
  /** The parts to write, by number. */
  parts: Map<number, MessageRecord[]>;
  /** Parts past the new last one, by number, to remove; "all" when what is stored is not known. */
  drop: number[] | "all";
  /** What is stored once the plan is carried out. */
  layout: Layout;
}

interface WasmChunkedSavePlan {
  headChanged: boolean;
  partsCount: number;
  putParts: number[];
  dropAll: boolean;
  dropParts: number[];
}

function headOf(history: PersistedState, parts: number): Head {
  const { messages: _omit, ...rest } = history;
  return { ...rest, parts };
}

/** Whether two records hold the same values, field by field; a list or record in them by reference. */
function sameRecord(a: object, b: object): boolean {
  if (a === b) return true;
  const ak = Object.keys(a);
  if (ak.length !== Object.keys(b).length) return false;
  for (const key of ak) {
    if (!Object.prototype.hasOwnProperty.call(b, key)) return false;
    if ((a as Record<string, unknown>)[key] !== (b as Record<string, unknown>)[key]) return false;
  }
  return true;
}

function samePart(a: MessageRecord[] | undefined, b: MessageRecord[]): boolean {
  if (!a || a.length !== b.length) return false;
  for (let i = 0; i < b.length; i++) if (!sameRecord(a[i]!, b[i]!)) return false;
  return true;
}

/** Computes one WASM chunk hash for a single stored or newly-sliced part. */
function hashPart(part: MessageRecord[]): string {
  if (part.length === 0) return EMPTY_PART_HASH;
  const hashes = computePartHashes(
    part.map((m) => JSON.stringify(m)),
    Math.max(part.length, PART),
  ) as string[];
  return hashes[0]!;
}

/** `layout`: what was written last, or null when that is not known and everything is written afresh. */
export function planSave(layout: Layout | null, history: PersistedState): SavePlan {
  const parts: MessageRecord[][] = [];
  for (let i = 0; i < history.messages.length; i += PART) parts.push(history.messages.slice(i, i + PART));
  const head = headOf(history, parts.length);
  const headJson = layout && sameRecord(layout.head, head) ? layout.headJson : JSON.stringify(head);

  let partHashes: string[];
  if (layout === null) {
    partHashes = computePartHashes(
      history.messages.map((m) => JSON.stringify(m)),
      PART,
    ) as string[];
  } else {
    partHashes = new Array<string>(parts.length);
    for (let i = 0; i < parts.length; i++) {
      const part = parts[i]!;
      if (i < layout.parts.length && i < layout.partHashes.length && samePart(layout.parts[i], part)) {
        partHashes[i] = layout.partHashes[i]!;
      } else {
        partHashes[i] = hashPart(part);
      }
    }
  }

  const plan = planChunkedSave(layout?.headJson ?? null, headJson, layout?.partHashes ?? null, partHashes) as WasmChunkedSavePlan;

  const put = new Map<number, MessageRecord[]>();
  for (const i of plan.putParts) {
    const part = parts[i];
    if (part !== undefined) put.set(i, part);
  }
  const drop: number[] | "all" = plan.dropAll ? "all" : plan.dropParts;
  return {
    head: plan.headChanged ? head : null,
    parts: put,
    drop,
    layout: { head, parts, headJson, partHashes },
  };
}

/** A history from its head and its parts as read; parts past the head's count, left by a failed write, are not taken. */
export function assemble(head: Head, parts: MessageRecord[][]): { history: PersistedState; layout: Layout } {
  const count = assemblePartIndices(head.parts, parts.length);
  const taken = parts.slice(0, count);
  const messages = taken.flat();
  const { parts: _count, ...rest } = head;
  const assembledHead: Head = taken.length === head.parts ? head : { ...rest, parts: taken.length };
  const headJson = JSON.stringify(assembledHead);
  const partHashes = taken.map(hashPart);
  return { history: { ...rest, messages }, layout: { head: assembledHead, parts: taken, headJson, partHashes } };
}
