import { test } from "node:test";
import assert from "node:assert/strict";
import type { MessageRecord } from "@meshnet/meshcore";
import { nextSplitGroupId, splitPartsGrouped } from "./composer.js";
import { countUnreadBubbles, foldMultipartMessages, parseMultipartPart, unreadBubbleIds } from "./multipart.js";

function incoming(id: string, sender: string, text: string, receivedAt: number): MessageRecord {
  return {
    id,
    conversation: "ch:1",
    direction: "in",
    sender,
    senderPrefix: null,
    ackTag: null,
    text,
    timestamp: Math.floor(receivedAt / 1000),
    receivedAt,
    status: null,
    txtType: 0,
    snr: 4.5,
    hops: 1,
    flood: false,
    route: null,
    echoes: [],
    attempt: 0,
    roundTripMs: null,
    retryPlan: null,
    error: null,
  };
}

test("splitPartsGrouped attaches invisible markers that survive round-trip parsing and separate streams", () => {
  const g1 = nextSplitGroupId();
  const g2 = nextSplitGroupId();
  assert.notEqual(g1, g2);

  const a = splitPartsGrouped("слово ".repeat(35).trim(), 90, g1);
  const b = splitPartsGrouped("текст ".repeat(35).trim(), 90, g2);
  assert.ok(a.length >= 2);
  assert.ok(b.length >= 2);

  // Suffix remains readable as ` (i/N)` on third-party clients.
  assert.ok(a[0]!.endsWith(` (1/${a.length})`));

  const parsedA = parseMultipartPart(a[0]!);
  const parsedB = parseMultipartPart(b[0]!);
  assert.equal(parsedA?.groupId, g1);
  assert.equal(parsedB?.groupId, g2);

  // Interleave parts out of order and ensure they assemble into two clean messages.
  const mixed: MessageRecord[] = [
    incoming("a1", "Wan7", a[0]!, 1000),
    incoming("b1", "Wan7", b[0]!, 2000),
    incoming("aLast", "Wan7", a[a.length - 1]!, 3000),
    incoming("bLast", "Wan7", b[b.length - 1]!, 4000),
  ];
  for (let i = 1; i < a.length - 1; i++) mixed.push(incoming(`a${i + 1}`, "Wan7", a[i]!, 5000 + i * 500));
  for (let i = 1; i < b.length - 1; i++) mixed.push(incoming(`b${i + 1}`, "Wan7", b[i]!, 8000 + i * 500));

  const folded = foldMultipartMessages(mixed, 12_000);
  assert.equal(folded.messages.length, 2);
  assert.equal(folded.byAnchor.get("a1")?.status, "complete");
  assert.equal(folded.byAnchor.get("b1")?.status, "complete");
  assert.equal(folded.messages[0]!.text, "слово ".repeat(35).trim());
  assert.equal(folded.messages[1]!.text, "текст ".repeat(35).trim());
});

test("out-of-order incoming parts show A2 gap while assembling and settle after timeout", () => {
  const parts = splitPartsGrouped("первая часть и вторая часть и третья часть и четвёртая часть", 45, 0);
  assert.ok(parts.length >= 3);
  const list = [
    incoming("m1", "Wan7", parts[0]!, 1_000),
    incoming("m3", "Wan7", parts[parts.length - 1]!, 4_000),
  ];

  const live = foldMultipartMessages(list, 10_000, 45_000);
  assert.equal(live.messages.length, 1);
  assert.equal(live.hasAssembling, true);
  const g = live.byAnchor.get("m1")!;
  assert.equal(g.status, "assembling");
  assert.ok(g.pieces.some((p) => p.kind === "gap"));

  const timedOut = foldMultipartMessages(list, 60_000, 45_000);
  assert.equal(timedOut.hasAssembling, false);
  assert.equal(timedOut.byAnchor.get("m1")?.status, "incomplete");
});

test("the unread divider counts the raw tail before folding four packets into one bubble", () => {
  const prior = incoming("old", "Ann", "already read", 100);
  const parts = [2, 1, 4, 3].map((n, i) => incoming("m" + n, "Bob", "word (" + n + "/4)", 1000 + i));
  const raw = [prior, ...parts];
  const folded = foldMultipartMessages(raw, 2000);
  assert.deepEqual(folded.messages.map((m) => m.id), ["old", "m2"]);
  assert.deepEqual(unreadBubbleIds(raw, folded, 4), ["m2"]);
  assert.deepEqual(unreadBubbleIds(raw, folded, 1), ["m2"]);
  assert.deepEqual(unreadBubbleIds(raw, folded, 0), []);
});

test("interleaved and late parts keep divider order and skip outgoing rows", () => {
  const raw = [
    incoming("a", "Ann", "begin (1/2)", 1000),
    incoming("b", "Bob", "another message", 2000),
    { ...incoming("own", "Me", "out", 2500), direction: "out" as const },
    incoming("c", "Ann", "end (2/2)", 3000),
  ];
  const folded = foldMultipartMessages(raw, 5000);
  assert.deepEqual(unreadBubbleIds(raw, folded, 2), ["a", "b"]);
  assert.deepEqual(unreadBubbleIds(raw, folded, 1), ["a"]);
  assert.deepEqual(unreadBubbleIds(raw, folded, 99), ["a", "b"]);
});

test("countUnreadBubbles collapses split packets into one unread bubble without folding history", () => {
  const parts = [1, 2, 3, 4].map((n) => incoming("p" + n, "Bob", "part (" + n + "/4)", 1000 * n));
  assert.equal(countUnreadBubbles(parts, 4), 1);
  assert.equal(countUnreadBubbles(parts, 3), 1);
  assert.equal(countUnreadBubbles(parts, 1), 1);
  assert.equal(countUnreadBubbles(parts, 0), 0);
  assert.equal(countUnreadBubbles([], 4), 4);
  assert.equal(countUnreadBubbles([...parts, incoming("m5", "Bob", "next", 5000)], 5), 2);
});
