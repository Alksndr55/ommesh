import assert from "node:assert/strict";
import { test } from "node:test";
import { hardwareEnterSends } from "./keyboard.js";

test("desktop plain Enter sends, Shift+Enter and IME composition do not", () => {
  assert.equal(hardwareEnterSends({ key: "Enter", code: "Enter", shiftKey: false, isComposing: false }, false, false), true);
  assert.equal(hardwareEnterSends({ key: "Enter", code: "NumpadEnter", shiftKey: false, isComposing: false }, false, false), true);
  assert.equal(hardwareEnterSends({ key: "Enter", code: "Enter", shiftKey: true, isComposing: false }, false, false), false);
  assert.equal(hardwareEnterSends({ key: "Enter", code: "Enter", shiftKey: false, isComposing: true }, false, false), false);
  assert.equal(hardwareEnterSends({ key: "a", code: "KeyA", shiftKey: false, isComposing: false }, false, false), false);
});

test("tablet with Bluetooth keyboard sends on Enter, soft keyboard keeps newline (#148)", () => {
  // Touch device with Bluetooth keyboard: soft keyboard is closed and hardware code is Enter / NumpadEnter.
  assert.equal(hardwareEnterSends({ key: "Enter", code: "Enter", shiftKey: false, isComposing: false }, true, false), true);
  assert.equal(hardwareEnterSends({ key: "Enter", code: "NumpadEnter", shiftKey: false, isComposing: false }, true, false), true);
  // Shift+Enter on Bluetooth keyboard inserts a newline.
  assert.equal(hardwareEnterSends({ key: "Enter", code: "Enter", shiftKey: true, isComposing: false }, true, false), false);
  // On-screen soft keyboard open: Return inserts a newline.
  assert.equal(hardwareEnterSends({ key: "Enter", code: "Enter", shiftKey: false, isComposing: false }, true, true), false);
  // Virtual IME event without hardware key code: Return inserts a newline.
  assert.equal(hardwareEnterSends({ key: "Enter", code: "", shiftKey: false, isComposing: false }, true, false), false);
});
