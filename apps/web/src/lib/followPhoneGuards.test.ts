import { test } from "node:test";
import assert from "node:assert/strict";
import {
  canFollowRadio,
  FOLLOW_FIX_MAX_AGE_MS,
  FOLLOW_FIX_MAX_FUTURE_MS,
  freshPhoneFix,
  reportedRadioGps,
  validPhoneFix,
} from "./followPhoneGuards.js";

const now = 100_000;
const fix = { lat: 54.99, lon: 73.37, accuracy: 3, at: now };

test("cached coordinates cannot survive the freshness window or far-future clock jumps", () => {
  assert.equal(freshPhoneFix(fix, now), true);
  assert.equal(freshPhoneFix(fix, now + FOLLOW_FIX_MAX_AGE_MS), true);
  // Slight forward GPS clock skew is tolerated.
  assert.equal(freshPhoneFix({ ...fix, at: now + 1_000 }, now), true);
  assert.equal(freshPhoneFix({ ...fix, at: now + FOLLOW_FIX_MAX_FUTURE_MS }, now), true);
  for (const at of [0, NaN, Infinity, now + FOLLOW_FIX_MAX_FUTURE_MS + 1, now - FOLLOW_FIX_MAX_AGE_MS - 1]) {
    assert.equal(freshPhoneFix({ ...fix, at }, now), false);
  }
});

test("reject nonfinite accuracy, malformed coordinates, and the radio's unset position", () => {
  for (const patch of [
    { accuracy: NaN },
    { accuracy: -1 },
    { lat: -91 },
    { lon: 181 },
    { lat: Infinity },
    { lat: 0, lon: 0 },
  ]) {
    assert.equal(validPhoneFix({ ...fix, ...patch }), false);
  }
  assert.equal(validPhoneFix({ ...fix, lon: 0 }), true);
});

test("do not write before GPS status or while backgrounded, unless hardware has no GPS", () => {
  assert.equal(canFollowRadio(undefined, true), false);
  assert.equal(canFollowRadio(null, true), false);
  assert.equal(canFollowRadio(reportedRadioGps({ gps: "1" }), true), false);
  assert.equal(canFollowRadio(reportedRadioGps({ gps: "0" }), true), true);
  assert.equal(canFollowRadio(reportedRadioGps({ gps: "?" }), true), false);
  assert.equal(canFollowRadio(reportedRadioGps({}), true), true);
  assert.equal(canFollowRadio(reportedRadioGps({}), false), false);
  // MCEP confirms no onboard GPS: stale gps=1 or unprobed state does not block foreground follow.
  assert.equal(reportedRadioGps({ gps: "1" }, false), false);
  assert.equal(canFollowRadio(undefined, true, false), true);
  assert.equal(canFollowRadio(undefined, false, false), false);
});
