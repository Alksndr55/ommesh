import { ErrCode, MeshCoreError, NoReplyError, TimeoutError, TransportClosedError, TxQueueError, type MessageRecord } from "@meshnet/meshcore";
import { t, type Key } from "./index.js";

/**
 * The protocol package speaks English to programmers; what of it reaches the
 * reader is said here in the reader's language. Anything else keeps its own words.
 */
const KNOWN: Record<string, Key> = {
  "The radio's memory is full. Remove a few contacts first.": "common.error.memoryFull",
  "not connected": "common.error.notConnected",
  "unknown contact": "common.error.unknownContact",
  "this sender is not in the contacts yet": "common.error.senderNotContact",
  "this channel is not on the radio": "common.error.channelGone",
  [TxQueueError.Full]: "common.error.queueFull",
  [TxQueueError.Expired]: "common.error.queueExpired",
  [TxQueueError.Failed]: "common.error.queueFailed",
  [TxQueueError.Unknown]: "common.error.queueUnknown",
  [TxQueueError.Disconnected]: "common.error.queueDisconnected",
};

/** Until TX is known, a route, retry countdown or lack of echoes would be misleading. */
export function transmissionNotice({ direction, status, error }: Pick<MessageRecord, "direction" | "status" | "error">): string | null {
  if (direction !== "out") return null;
  if (status === "queued") return t("chats.status.queuedTitle");
  if (status === "sending") return t("chats.details.waitingTx");
  if (status === "failed") return error && Object.prototype.hasOwnProperty.call(KNOWN, error) ? t(KNOWN[error]!) : t("chats.status.failed");
  return null;
}

/** An error as the reader should read it. */
export function errorText(error: unknown): string {
  if (error instanceof NoReplyError) return t("common.error.noReply", { seconds: /(\d+) s$/.exec(error.message)?.[1] ?? "?" });
  if (error instanceof TimeoutError) return t("common.error.timedOut");
  if (error instanceof TransportClosedError) return t("common.error.linkClosed");
  // A send the radio had no free packet for: its few are all queued on a busy air. An anonymous
  // request also says so when the contacts are full, so it keeps the radio's words.
  if (error instanceof MeshCoreError && error.code === ErrCode.TableFull && error.command.startsWith("send") && error.command !== "sendAnonReq") {
    return t("common.error.radioBusy");
  }
  if (error instanceof MeshCoreError) return t("common.error.refused", { reason: error.message });
  const message = error instanceof Error ? error.message : String(error);
  const known = KNOWN[message];
  if (known) return t(known);
  const long = /^message is (\d+) bytes; the radio carries at most (\d+)$/.exec(message);
  if (long) return t("common.error.tooLong", { bytes: long[1]!, max: long[2]! });
  return message;
}
