import { test } from "node:test";
import assert from "node:assert/strict";
import type { SessionState } from "@meshnet/meshcore";
import { remoteWaitLabel } from "./remoteWait.js";

const KEY_A = "aa".repeat(32);
const KEY_B = "bb".repeat(32);

test("idle queue reports neither active nor queued", () => {
  const remote: SessionState["remote"] = { active: null, queued: [] };
  assert.deepEqual(remoteWaitLabel(remote, KEY_A, "status", 10_000), { active: false, queued: false, text: null });
});

test("an active request counts down in whole seconds and never reads zero", () => {
  const remote: SessionState["remote"] = {
    active: { id: "r1", key: KEY_A, label: "status", startedAt: 10_000, until: 25_000 },
    queued: [],
  };
  assert.deepEqual(remoteWaitLabel(remote, KEY_A, "status", 10_000), { active: true, queued: false, text: "15 s" });
  assert.deepEqual(remoteWaitLabel(remote, KEY_A, "status", 12_100), { active: true, queued: false, text: "13 s" });
  assert.deepEqual(remoteWaitLabel(remote, KEY_A, "status", 24_950), { active: true, queued: false, text: "1 s" });
  assert.deepEqual(remoteWaitLabel(remote, KEY_A, "status", 26_000), { active: true, queued: false, text: "1 s" });
  // Another label or another node does not match.
  assert.deepEqual(remoteWaitLabel(remote, KEY_A, "telemetry", 12_100), { active: false, queued: false, text: null });
  assert.deepEqual(remoteWaitLabel(remote, KEY_B, "status", 12_100), { active: false, queued: false, text: null });
});

test("a request handed to the radio with no deadline yet is active without a number", () => {
  const remote: SessionState["remote"] = {
    active: { id: "r1", key: KEY_A, label: "sign in by flood", startedAt: 10_000, until: null },
    queued: [],
  };
  assert.deepEqual(remoteWaitLabel(remote, KEY_A, "sign in by flood", 10_200), { active: true, queued: false, text: null });
});

test("a request waiting behind another reads as queued", () => {
  const remote: SessionState["remote"] = {
    active: { id: "r1", key: KEY_A, label: "status", startedAt: 10_000, until: 25_000 },
    queued: [{ id: "r2", key: KEY_A, label: "telemetry", startedAt: null, until: null }],
  };
  assert.deepEqual(remoteWaitLabel(remote, KEY_A, "telemetry", 12_000), { active: false, queued: true, text: "queued" });
});
