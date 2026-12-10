/**
 * The active session facade, and the hooks that read it.
 *
 * Multiple radios can stay connected simultaneously (see `radios.ts`), each with
 * its own `MeshSession` backed by the shared `IndexedDbStorage`. Components and
 * single-radio helpers keep importing `session`, `useSession`, and `useSelector`
 * from here: `session` delegates every call to the currently displayed slot and
 * re-binds active-following listeners whenever the user switches radios.
 */

import { useSyncExternalStore } from "react";
import {
  MeshSession,
  type ContactRecord,
  type HeardPacket,
  type IncomingPeerData,
  type MessageRecord,
  type PeerDataDelivery,
  type SessionState,
} from "@meshnet/meshcore";
import { isHidden, reactionHidden, subscribeBlocks } from "./blocked.js";
import { warmMessageIndex } from "./messageSearch.js";
import { IndexedDbStorage } from "./storage.js";
import { pushTrace } from "./trace.js";

export const storage = new IndexedDbStorage();

// A blocked sender's messages and channel reactions count toward no unread (blocked.ts); recounted as the list changes.
const reactionIsHidden = (conversation: string, by: string) => conversation.startsWith("ch:") && reactionHidden(by);
const allSessions = new Set<MeshSession>();

subscribeBlocks(() => {
  for (const s of allSessions) s.setHidden(isHidden, reactionIsHidden);
});

/** Creates an isolated `MeshSession` sharing IndexedDB storage and block-list filtering. */
export function createRadioSession(): MeshSession {
  const created = new MeshSession({
    appName: "Ommesh",
    storage,
    trace: pushTrace,
  });
  created.setHidden(isHidden, reactionIsHidden);
  allSessions.add(created);
  return created;
}

/** Releases a disposed slot's session from block-list updates. */
export function releaseRadioSession(target: MeshSession): void {
  allSessions.delete(target);
}

let active: MeshSession = createRadioSession();

const stateListeners = new Set<() => void>();
const receivedListeners = new Set<(message: MessageRecord) => void>();
const discoveredListeners = new Set<(contact: ContactRecord) => void>();
const heardListeners = new Set<(packet: HeardPacket) => void>();
const peerDataListeners = new Set<(packet: IncomingPeerData) => void>();
const peerDataDeliveryListeners = new Set<(delivery: PeerDataDelivery) => void>();

/** Parts of the state that change with the traffic on the air and that `useSession` leaves out. */
const QUIET: ReadonlySet<string> = new Set<keyof SessionState>(["log"]);

/**
 * The state as `useSession` last showed it. It moves on when anything but a quiet part
 * changes, and then carries the quiet parts as they are by that time.
 */
let shown = active.getState();
const shownListeners = new Set<() => void>();

/**
 * While the radio's queue is read, a phone's after a day asleep thousands of
 * messages long, the screens are drawn again this often rather than for every
 * message; once it is read, at once.
 */
const SYNC_DRAW_MS = 200;
let drawLater: ReturnType<typeof setTimeout> | null = null;

function show(force = false): void {
  const next = active.getState();
  if (!force && next === shown) return;
  const loud = force || (Object.keys(next) as (keyof SessionState)[]).some((key) => !QUIET.has(key) && next[key] !== shown[key]);
  if (!loud) return;
  const messagesChanged = next.messages !== shown.messages;
  const wasSyncing = shown.syncing;
  shown = next;
  // Warm the search index in idle slices once history loads or settles, so the first search never stalls.
  if (!next.syncing && (messagesChanged || wasSyncing || force)) warmMessageIndex(next.messages);
  for (const listener of shownListeners) listener();
}

let detachBridge: (() => void) | null = null;

function bindActiveBridge(target: MeshSession): void {
  detachBridge?.();
  const stopState = target.subscribe(() => {
    for (const listener of stateListeners) listener();
    if (target.getState().syncing) {
      drawLater ??= setTimeout(() => {
        drawLater = null;
        show();
      }, SYNC_DRAW_MS);
      return;
    }
    if (drawLater) clearTimeout(drawLater);
    drawLater = null;
    show();
  });
  const stopReceived = target.onReceived((message) => {
    for (const listener of receivedListeners) listener(message);
  });
  const stopDiscovered = target.onDiscovered((contact) => {
    for (const listener of discoveredListeners) listener(contact);
  });
  const stopHeard = target.onHeard((packet) => {
    for (const listener of heardListeners) listener(packet);
  });
  const stopPeerData = target.onPeerData((packet) => {
    for (const listener of peerDataListeners) listener(packet);
  });
  const stopPeerDelivery = target.onPeerDataDelivery((delivery) => {
    for (const listener of peerDataDeliveryListeners) listener(delivery);
  });
  detachBridge = () => {
    stopState();
    stopReceived();
    stopDiscovered();
    stopHeard();
    stopPeerData();
    stopPeerDelivery();
  };
}

bindActiveBridge(active);

/** Returns the raw `MeshSession` backing the currently displayed radio slot. */
export function getActiveSession(): MeshSession {
  return active;
}

/** Switches the `session` facade and React hooks to another slot's `MeshSession`. */
export function setActiveSession(next: MeshSession): void {
  if (next === active) return;
  if (drawLater) clearTimeout(drawLater);
  drawLater = null;
  active = next;
  bindActiveBridge(next);
  show(true);
  for (const listener of stateListeners) listener();
}

function subscribeActive(listener: () => void): () => void {
  stateListeners.add(listener);
  return () => stateListeners.delete(listener);
}

/**
 * Delegating facade over the currently active slot's `MeshSession`.
 * Subscriptions registered here follow the active slot automatically when switching radios.
 */
export const session: MeshSession = new Proxy({} as MeshSession, {
  get(_target, prop) {
    if (prop === "subscribe") return subscribeActive;
    if (prop === "onReceived") {
      return (listener: (message: MessageRecord) => void) => {
        receivedListeners.add(listener);
        return () => receivedListeners.delete(listener);
      };
    }
    if (prop === "onDiscovered") {
      return (listener: (contact: ContactRecord) => void) => {
        discoveredListeners.add(listener);
        return () => discoveredListeners.delete(listener);
      };
    }
    if (prop === "onHeard") {
      return (listener: (packet: HeardPacket) => void) => {
        heardListeners.add(listener);
        return () => heardListeners.delete(listener);
      };
    }
    if (prop === "onPeerData") {
      return (listener: (packet: IncomingPeerData) => void) => {
        peerDataListeners.add(listener);
        return () => peerDataListeners.delete(listener);
      };
    }
    if (prop === "onPeerDataDelivery") {
      return (listener: (delivery: PeerDataDelivery) => void) => {
        peerDataDeliveryListeners.add(listener);
        return () => peerDataDeliveryListeners.delete(listener);
      };
    }
    const value = Reflect.get(active, prop, active) as unknown;
    return typeof value === "function" ? value.bind(active) : value;
  },
});

function subscribeShown(listener: () => void): () => void {
  shownListeners.add(listener);
  return () => shownListeners.delete(listener);
}

/** The whole state of the active radio, except that a change to a quiet part alone (the log) does not re-render. */
export function useSession(): SessionState {
  return useSyncExternalStore(subscribeShown, () => shown);
}

export function useSelector<T>(select: (state: SessionState) => T): T {
  return useSyncExternalStore(subscribeActive, () => select(active.getState()));
}
