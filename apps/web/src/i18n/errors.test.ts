import { test } from "node:test";
import assert from "node:assert/strict";
import { ErrCode, MeshCoreError, TxQueueError } from "@meshnet/meshcore";
import { errorText, transmissionNotice } from "./errors.js";
import { registerLanguages, setLanguagePreference } from "./index.js";
import chats from "./ru/chats.json";
import common from "./ru/common.json";

test("a send the radio had no room for reads as a busy radio; a full table elsewhere keeps the radio's words", () => {
  assert.match(errorText(new MeshCoreError(ErrCode.TableFull, "sendTracePath")), /^The radio is busy/);
  assert.match(errorText(new MeshCoreError(ErrCode.TableFull, "sendTextMessage")), /^The radio is busy/);
  assert.equal(errorText(new MeshCoreError(ErrCode.TableFull, "sendAnonReq")), "The radio refused: sendAnonReq: table full");
  assert.equal(errorText(new MeshCoreError(ErrCode.TableFull, "addUpdateContact")), "The radio refused: addUpdateContact: table full");
  assert.equal(errorText(new MeshCoreError(ErrCode.NotFound, "sendTracePath")), "The radio refused: sendTracePath: not found");
});

test("Queue60 failures read in the current language, including after a language change", async (t) => {
  registerLanguages({ ru: async () => ({ chats, common }) });
  t.after(() => setLanguagePreference("en"));
  const reason = (error: string) => transmissionNotice({ direction: "out", status: "failed", error });
  const errors = [TxQueueError.Full, TxQueueError.Expired, TxQueueError.Failed, TxQueueError.Unknown, TxQueueError.Disconnected];
  assert.match(reason(TxQueueError.Full)!, /queue is full/);
  assert.match(reason(TxQueueError.Expired)!, /60 seconds/);
  assert.match(reason(TxQueueError.Failed)!, /could not send/);
  for (const error of [TxQueueError.Unknown, TxQueueError.Disconnected]) assert.match(reason(error)!, /duplicate/);
  await setLanguagePreference("ru");
  assert.deepEqual(errors.map(reason), [common["error.queueFull"], common["error.queueExpired"], common["error.queueFailed"], common["error.queueUnknown"], common["error.queueDisconnected"]]);
  for (const error of errors) assert.equal(errorText(new Error(error)), reason(error));
});

test("a transmission notice only replaces outgoing details before TX or on failure", () => {
  const m = { direction: "out", error: TxQueueError.Full } as const;
  assert.match(transmissionNotice({ ...m, status: "sending" })!, /confirm transmission/);
  assert.match(transmissionNotice({ ...m, status: "queued" })!, /Waiting for the radio/);
  for (const status of ["sent", "unheard", "unconfirmed", "delivered"] as const) {
    assert.equal(transmissionNotice({ ...m, status }), null);
  }
  assert.equal(transmissionNotice({ direction: "in", status: "failed", error: TxQueueError.Full }), null);
  assert.equal(transmissionNotice({ direction: "out", status: "failed", error: "private details" }), "Send failed.");
});
