/**
 * The history file: what Ommesh writes when a radio's history is saved and
 * reads when one is brought in. Its schema is public (docs/history-format.md
 * and docs/schema/history-v1.json) so that other programs can write and read
 * it too, and this module is the app's side of it. The file names things its
 * own way rather than as this app's records do, so the records can change
 * while the file stays as documented.
 */

import {
  AdvType,
  type ContactRecord,
  type MessageRecord,
  type MessageStatus,
  type RemovedBy,
  type SessionState,
} from "@meshnet/meshcore";
import {
  historyConversationOf,
  historyFileName as wasmHistoryFileName,
  parseHistory as wasmParseHistory,
  readHistory as wasmReadHistory,
  writeHistory as wasmWriteHistory,
} from "@meshnet/meshcore-wasm";

export const HISTORY_FORMAT = "ommesh-history";
export const HISTORY_VERSION = 1;
export const HISTORY_SCHEMA = "https://raw.githubusercontent.com/cm4ker/ommesh/master/docs/schema/history-v1.json";

export type ContactKind = "chat" | "repeater" | "room" | "sensor";

/** A chat is named by what stays the same on every radio: a channel's secret, a node's key. */
export type HistoryChat = { channel: string } | { contact: string } | { prefix: string };

export interface HistoryChannel {
  secret: string;
  name: string;
}

export interface HistoryContact {
  key: string;
  name?: string;
  kind?: ContactKind;
  /** Where the contact was when the file was written: on the radio, taken off it, or heard but not kept. */
  on?: "radio" | "removed" | "heard";
  removedBy?: RemovedBy;
  flags?: number;
  lat?: number;
  lon?: number;
  lastAdvert?: string;
  lastHeard?: string;
  /** Null: no route, the next message floods. Empty: a neighbour heard direct. */
  route?: string[] | null;
}

export interface HistoryEcho {
  path: string[];
  snr: number;
}

export interface HistoryMessage {
  id?: string;
  chat: HistoryChat;
  direction: "in" | "out";
  text: string;
  /** By the sender's clock. */
  sentAt: string;
  /** By the clock of the device that kept the history. */
  receivedAt?: string;
  from?: { name?: string; key?: string };
  roomPost?: boolean;
  snr?: number;
  hops?: number;
  status?: MessageStatus;
  roundTripMs?: number;
  error?: string;
  route?: string[];
  echoes?: HistoryEcho[];
}

/** What a history holds, whatever wrote it. */
export interface HistoryBody {
  channels: HistoryChannel[];
  contacts: HistoryContact[];
  messages: HistoryMessage[];
}

export interface HistoryFile extends HistoryBody {
  $schema?: string;
  format: typeof HISTORY_FORMAT;
  version: number;
  exportedAt?: string;
  app?: string;
  radio: { key: string; name?: string };
}

/** Why a file could not be read as a history: not one at all, one from a newer app, or one with a field wrong at `path`. */
export class HistoryFileError extends Error {
  constructor(
    readonly kind: "notHistory" | "newer" | "field",
    readonly path = "",
  ) {
    super(kind === "field" ? `the history file is wrong at ${path}` : kind === "newer" ? "the history file is of a newer version" : "not a history file");
  }
}

export const KIND_TYPES: Record<ContactKind, number> = { chat: AdvType.Chat, repeater: AdvType.Repeater, room: AdvType.Room, sensor: AdvType.Sensor };

type HistoryEnvelope =
  | { ok: true; value: HistoryFile }
  | { ok: false; error: { kind: "notHistory" | "newer" | "field"; path: string; message: string } };

function unwrapHistoryEnvelope(envelope: HistoryEnvelope): HistoryFile {
  if (!envelope.ok) throw new HistoryFileError(envelope.error.kind, envelope.error.path);
  return envelope.value;
}

function contactInputOf(c: ContactRecord) {
  return {
    key: c.key,
    prefix: c.prefix,
    type: c.type,
    flags: c.flags,
    outPathLen: c.outPathLen,
    outPath: c.outPath,
    name: c.name,
    lastAdvert: c.lastAdvert,
    lat: c.lat,
    lon: c.lon,
    lastMod: c.lastMod,
    lastHeardAt: c.lastHeardAt ?? null,
    pathSince: c.pathSince ?? null,
    unsaved: Boolean(c.unsaved),
  };
}

function messageInputOf(m: MessageRecord) {
  return {
    id: m.id,
    conversation: m.conversation,
    direction: m.direction,
    text: m.text,
    sender: m.sender ?? null,
    senderPrefix: m.senderPrefix ?? null,
    timestamp: m.timestamp,
    receivedAt: m.receivedAt,
    snr: m.snr ?? null,
    hops: m.hops ?? null,
    txtType: m.txtType,
    status: m.status ?? null,
    roundTripMs: m.roundTripMs ?? null,
    error: m.error ?? null,
    echoes: m.echoes.map((e) => ({ path: e.path, snr: e.snr })),
    route: m.route ?? null,
  };
}

function isPlainObject(value: unknown): value is Record<string, unknown> {
  return value !== null && typeof value === "object" && !Array.isArray(value);
}

/**
 * Prepares an arbitrary JS value for `serde_wasm_bindgen` -> `serde_json::Value`
 * without letting non-JSON values (`NaN`, `Infinity`, `undefined` in arrays, etc.)
 * abort deserialization and get misclassified as `notHistory` instead of a `field`
 * error at their exact dotted path.
 */
function sanitizeForWasm(value: unknown, key?: string): unknown {
  if (Array.isArray(value)) {
    return Array.from(value, (el) => {
      if (el === undefined || (typeof el === "number" && !Number.isFinite(el))) return null;
      if (typeof el === "bigint" || typeof el === "symbol" || typeof el === "function") return null;
      return sanitizeForWasm(el);
    });
  }
  if (isPlainObject(value)) {
    const out: Record<string, unknown> = {};
    for (const [k, v] of Object.entries(value)) {
      if (v === undefined) continue;
      out[k] = sanitizeForWasm(v, k);
    }
    return out;
  }
  if ((typeof value === "number" && !Number.isFinite(value)) || typeof value === "bigint" || typeof value === "symbol" || typeof value === "function") {
    return key === "from" || key === "radio" ? null : { __nonFiniteNumber__: true };
  }
  return value;
}

// ---- writing ----

/** The radio's history as a file: every chat, contact and message there is, nothing about this app's settings. */
export function writeHistory(state: Pick<SessionState, "self" | "channels" | "contacts" | "removed" | "messages">, app: string, now: number): HistoryFile {
  const self = state.self;
  const json = wasmWriteHistory({
    self: self ? { key: self.key, name: self.name, prefix: self.prefix ?? "" } : null,
    channels: state.channels.map((c) => ({ index: c.index, name: c.name, secret: c.secret })),
    contacts: Object.values(state.contacts).map(contactInputOf),
    removed: Object.values(state.removed).map((r) => ({ contact: contactInputOf(r.contact), at: r.at, by: r.by })),
    messages: state.messages.map(messageInputOf),
    app,
    now,
  });
  return JSON.parse(json) as HistoryFile;
}

/** A name for the file that says whose history it is and when it was saved, safe on every system. */
export function historyFileName(radioName: string, now: number): string {
  return wasmHistoryFileName(radioName, now, -new Date(now).getTimezoneOffset());
}

// ---- reading ----

/** A history file read and checked; keys, secrets and hashes come back lower-case, and absent lists empty. */
export function parseHistory(text: string): HistoryFile {
  return unwrapHistoryEnvelope(wasmParseHistory(text) as HistoryEnvelope);
}

/** A history already read as JSON, checked as `parseHistory` checks one: the history inside a radio's copy is one. */
export function readHistory(json: unknown): HistoryFile {
  const sanitized = isPlainObject(json) ? sanitizeForWasm(json) : null;
  return unwrapHistoryEnvelope(wasmReadHistory(sanitized) as HistoryEnvelope);
}

/** The chat a message of the file goes to on this radio, or null for a channel no slot holds. */
export function conversationOf(chat: HistoryChat, slots: Map<string, number>): string | null {
  return historyConversationOf(chat, Object.fromEntries(slots)) ?? null;
}
