/**
 * 3-level Cyrillic lookalike packing and reading back — backed by Rust
 * `meshcore-domain::text` via WASM.
 */

import * as wasm from "@meshnet/meshcore-wasm";
import { useMemo, useSyncExternalStore } from "react";
import { readSetting, writeSetting } from "./storage.js";

const EXACT: Record<string, string> = {
  а: "a",
  е: "e",
  о: "o",
  р: "p",
  с: "c",
  х: "x",
  і: "i",
  А: "A",
  В: "B",
  Е: "E",
  К: "K",
  М: "M",
  Н: "H",
  О: "O",
  Р: "P",
  С: "C",
  Т: "T",
  Х: "X",
  І: "I",
};

const NEAR: Record<string, string> = { у: "y", У: "Y", ё: "e", Ё: "E", З: "3", Ь: "b" };

export const TWINS: Readonly<Record<string, string>> = { ...EXACT, ...NEAR };

export interface LookalikePrefs {
  on: boolean;
  near: boolean;
  cursive: boolean;
  read: boolean;
}

export const ALL_SETS: Pick<LookalikePrefs, "on" | "near" | "cursive"> = { on: true, near: true, cursive: true };

export function packLookalikes(text: string, prefs: Pick<LookalikePrefs, "on" | "near" | "cursive">): string {
  return wasm.packLookalikesFlags(text, prefs.on, prefs.near, prefs.cursive);
}

export function looksDifferent(c: string): boolean {
  return wasm.looksDifferent(c);
}

export function asCyrillic(text: string): string {
  return wasm.decodeLookalikes(text);
}

const KEY = "meshnet.lookalikes";
let prefs: LookalikePrefs = { on: true, near: false, cursive: false, read: true, ...readSetting<Partial<LookalikePrefs>>(KEY, {}) };
const listeners = new Set<() => void>();

export function getLookalikePrefs(): LookalikePrefs {
  return prefs;
}

export function setLookalikePrefs(patch: Partial<LookalikePrefs>): void {
  prefs = { ...prefs, ...patch };
  writeSetting(KEY, prefs);
  for (const listener of listeners) listener();
}

export function useLookalikePrefs(): LookalikePrefs {
  return useSyncExternalStore(
    (listener) => {
      listeners.add(listener);
      return () => listeners.delete(listener);
    },
    () => prefs,
  );
}

export function shownText(text: string): string {
  return prefs.read ? asCyrillic(text) : text;
}

export function useShownText(text: string): string {
  const { read } = useLookalikePrefs();
  return useMemo(() => (read ? asCyrillic(text) : text), [read, text]);
}
