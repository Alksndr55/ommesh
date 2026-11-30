/**
 * Channel and direct message reactions — backed by Rust `meshcore-protocol::reaction` via WASM.
 */

import * as wasm from "@meshnet/meshcore-wasm";

export const REACTION_DATA_TYPE = 0xff0e;
export const MESSAGE_HASH_SIZE = 5;

export interface Reaction {
  target: Uint8Array;
  emoji: string;
  by: string;
  stamp: number;
}

export async function messageHash(text: string, timestamp: number): Promise<Uint8Array> {
  return wasm.messageHash(text, timestamp >>> 0);
}

export function encodeReaction(reaction: Reaction): Uint8Array {
  return wasm.encodeReaction({
    target: Array.from(reaction.target),
    emoji: reaction.emoji,
    by: reaction.by,
    stamp: reaction.stamp >>> 0,
  });
}

export function decodeReaction(data: Uint8Array): Reaction | null {
  const raw = wasm.decodeReaction(data) as Reaction | null;
  if (!raw) return null;
  return {
    ...raw,
    target: raw.target instanceof Uint8Array ? raw.target : new Uint8Array(raw.target as unknown as number[]),
  };
}

export interface TextReaction {
  emoji: string;
  to: string;
  target: Uint8Array;
}

export function crockford(bytes: Uint8Array): string {
  return wasm.crockford(bytes);
}

export function parseTextReaction(text: string): TextReaction | null {
  const raw = wasm.parseTextReaction(text) as TextReaction | null;
  if (!raw) return null;
  return {
    ...raw,
    target: raw.target instanceof Uint8Array ? raw.target : new Uint8Array(raw.target as unknown as number[]),
  };
}

export function directReactionText(emoji: string, target: Uint8Array): string {
  return wasm.directReactionText(emoji, target);
}

export function parseDirectReaction(text: string): { emoji: string; target: Uint8Array } | null {
  const raw = wasm.parseDirectReaction(text) as { emoji: string; target: Uint8Array } | null;
  if (!raw) return null;
  return {
    emoji: raw.emoji,
    target: raw.target instanceof Uint8Array ? raw.target : new Uint8Array(raw.target as unknown as number[]),
  };
}

export function looksLikeEmoji(text: string): boolean {
  return wasm.looksLikeEmoji(text);
}
