/**
 * Rich inline text formatting (`**bold**`, `__italic__`, `~~struck~~`, `` `mono` ``,
 * `||hidden||`, ```` ```block``` ````, `$$formula$$`) — backed by Rust
 * `meshcore-domain::format` via WASM.
 */

import * as wasm from "@meshnet/meshcore-wasm";

export type FormatKind = "bold" | "italic" | "strike" | "code" | "block" | "spoiler" | "math";

export type FormatNode =
  | { kind: "text"; text: string }
  | { kind: FormatKind; children: FormatNode[] };

export function parseFormat(text: string): FormatNode[] {
  return wasm.parseFormat(text) as FormatNode[];
}

export const HIDDEN = "▒▒▒";

export function plainText(text: string): string {
  return wasm.plainText(text);
}

export interface FormatRun {
  start: number;
  end: number;
  marker: boolean;
  kinds: readonly FormatKind[];
}

export function formatRuns(text: string): FormatRun[] {
  return wasm.formatRunsUtf16(text) as FormatRun[];
}

export type FormatChoice = "bold" | "italic" | "strike" | "code" | "spoiler";

export function toggleFormat(
  text: string,
  start: number,
  end: number,
  choice: FormatChoice,
): { text: string; start: number; end: number } | null {
  return (wasm.toggleFormatUtf16(text, start, end, choice) as { text: string; start: number; end: number } | null) ?? null;
}

export function formatAround(text: string, start: number, end: number, choice: FormatChoice): boolean {
  return wasm.formatAroundUtf16(text, start, end, choice);
}

export const FORMAT_CHOICES: readonly FormatChoice[] = ["bold", "italic", "strike", "code", "spoiler"];

const KEY_OF: Record<FormatChoice, { shift: boolean; key: string }> = {
  bold: { shift: false, key: "B" },
  italic: { shift: false, key: "I" },
  strike: { shift: true, key: "X" },
  code: { shift: true, key: "M" },
  spoiler: { shift: true, key: "P" },
};

export function keysOf(choice: FormatChoice, mac: boolean): string {
  const { shift, key } = KEY_OF[choice];
  return mac ? `${shift ? "⇧" : ""}⌘${key}` : `Ctrl+${shift ? "Shift+" : ""}${key}`;
}

export function formatKey(e: { key: string; code: string; ctrlKey: boolean; metaKey: boolean; shiftKey: boolean; altKey: boolean }): FormatChoice | null {
  if (!(e.ctrlKey || e.metaKey) || e.altKey) return null;
  if (!e.shiftKey) return e.code === "KeyB" ? "bold" : e.code === "KeyI" ? "italic" : null;
  return e.code === "KeyX" ? "strike" : e.code === "KeyM" ? "code" : e.code === "KeyP" ? "spoiler" : null;
}
