import type { ChannelRecord, ContactRecord, ImportedHistory, MessageRecord, MessageStatus } from "@meshnet/meshcore";
import { planHistoryImport, readHistoryOrBackup as wasmReadHistoryOrBackup } from "@meshnet/meshcore-wasm";
import { HistoryFileError, type HistoryBody, type HistoryContact, type HistoryFile } from "./format.js";
import { readMeshCoreApp } from "./meshcoreApp.js";

/** A history picked to bring in, whichever app wrote it, before it is matched to the radio. */
export interface HistorySource {
  kind: "ommesh" | "meshcoreApp";
  /** The radio it is the history of; null when the source does not say. */
  radioKey: string | null;
  body: HistoryBody;
  /** Lines of a repeater's console the source held, left behind. */
  console: number;
}

const SQLITE = "SQLite format 3\u0000";

type HistoryEnvelope =
  | { ok: true; value: HistoryFile }
  | { ok: false; error: { kind: "notHistory" | "newer" | "field"; path: string; message: string } };

interface WasmImportedMessage {
  id: string;
  conversation: string;
  direction: "in" | "out";
  text: string;
  sender: string | null;
  senderPrefix: string | null;
  timestamp: number;
  receivedAt: number;
  snr: number | null;
  hops: number | null;
  txtType: number;
  status: MessageStatus | null;
  roundTripMs: number | null;
  attempt: number;
  error: string | null;
  echoes: { path: string[]; snr: number }[];
  route: string[] | null;
}

interface WasmImportPlan {
  kind: HistorySource["kind"];
  history: {
    messages: WasmImportedMessage[];
    contacts: ContactRecord[];
    removed: ImportedHistory["removed"];
    heard: ContactRecord[];
  };
  chats: number;
  from: number | null;
  to: number | null;
  left: ImportPlan["left"];
}

type PlanImportEnvelope =
  | { ok: true; value: WasmImportPlan }
  | { ok: false; error: { kind: "otherRadio"; radioKey: string; message: string } };

/** A picked file read as a history: the MeshCore app's database by its first bytes, anything else as a history file. */
export function readHistorySource(bytes: Uint8Array): HistorySource {
  if (bytes.length >= 16 && String.fromCharCode(...bytes.subarray(0, 16)) === SQLITE) {
    const { radioKey, body, console } = readMeshCoreApp(bytes);
    return { kind: "meshcoreApp", radioKey, body, console };
  }
  let text: string;
  try {
    text = new TextDecoder("utf-8", { fatal: true }).decode(bytes);
  } catch {
    throw new HistoryFileError("notHistory");
  }
  const res = wasmReadHistoryOrBackup(text) as HistoryEnvelope;
  if (!res.ok) throw new HistoryFileError(res.error.kind, res.error.path);
  const file = res.value;
  return { kind: "ommesh", radioKey: file.radio.key, body: file, console: 0 };
}

export interface ImportTarget {
  self: { key: string; name: string; prefix: string };
  /** The radio's channel slots now: a channel's messages go to the slot that holds its secret. */
  channels: ChannelRecord[];
  /** Contacts this app knows, to name a room post's author. */
  contacts: Record<string, ContactRecord>;
  now: number;
}

/** What bringing a history in would do, for the reader to see before it is done. */
export interface ImportPlan {
  kind: HistorySource["kind"];
  history: ImportedHistory;
  /** Chats the messages go to. */
  chats: number;
  /** When the first and last of them arrived, local ms; null without messages. */
  from: number | null;
  to: number | null;
  left: {
    /** Channels no slot on the radio holds now, by name, with how many messages each had. */
    channels: { name: string; messages: number }[];
    console: number;
    /** Nodes heard but not kept that have been quiet longer than the list keeps them. */
    quietNodes: number;
  };
}

/** Thrown for a history of another radio than the one it would go to. */
export class OtherRadioError extends Error {
  constructor(readonly radioKey: string) {
    super(`this history belongs to radio ${radioKey.slice(0, 8)}`);
  }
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

function toMessageRecord(m: WasmImportedMessage): MessageRecord {
  return {
    id: m.id,
    conversation: m.conversation,
    direction: m.direction,
    text: m.text,
    sender: m.sender,
    senderPrefix: m.senderPrefix,
    timestamp: m.timestamp,
    receivedAt: m.receivedAt,
    snr: m.snr,
    hops: m.hops,
    txtType: m.txtType,
    status: m.status,
    ackTag: null,
    roundTripMs: m.roundTripMs,
    flood: null,
    attempt: m.attempt,
    error: m.error,
    echoes: m.echoes,
    route: m.route,
    retryPlan: null,
  };
}

/** The history matched to the radio: channels to its slots, messages to its records, contacts sorted by where they go. */
export function planImport(source: HistorySource, target: ImportTarget): ImportPlan {
  const res = planHistoryImport(
    {
      kind: source.kind,
      radioKey: source.radioKey,
      body: {
        channels: source.body.channels,
        contacts: source.body.contacts,
        messages: source.body.messages,
      },
      console: source.console,
    },
    {
      self: { key: target.self.key, name: target.self.name, prefix: target.self.prefix },
      channels: target.channels.map((c) => ({ index: c.index, name: c.name, secret: c.secret })),
      contacts: Object.values(target.contacts).map(contactInputOf),
      now: target.now,
    },
    target.now,
  ) as PlanImportEnvelope;
  if (!res.ok) throw new OtherRadioError(res.error.radioKey);
  const plan = res.value;
  return {
    kind: plan.kind,
    history: {
      messages: plan.history.messages.map(toMessageRecord),
      contacts: plan.history.contacts,
      removed: plan.history.removed,
      heard: plan.history.heard,
    },
    chats: plan.chats,
    from: plan.from,
    to: plan.to,
    left: plan.left,
  };
}

export function contactRecord(c: HistoryContact, now: number): ContactRecord {
  const { on: _on, removedBy: _removedBy, ...rest } = c;
  const res = planHistoryImport(
    {
      kind: "ommesh",
      radioKey: null,
      body: { channels: [], contacts: [rest], messages: [] },
      console: 0,
    },
    {
      self: { key: "", name: "", prefix: "" },
      channels: [],
      contacts: [],
      now,
    },
    now,
  ) as PlanImportEnvelope;
  if (!res.ok) throw new OtherRadioError(res.error.radioKey);
  return res.value.history.contacts[0]!;
}
