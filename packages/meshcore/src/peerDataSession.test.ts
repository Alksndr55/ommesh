import assert from "node:assert/strict";
import { test } from "node:test";
import { ByteWriter, fromHex, toHex } from "./protocol/bytes.js";
import { AdvType, Cmd, ErrCode, OUT_PATH_UNKNOWN, Push, Resp } from "./protocol/codes.js";
import { MCRS_VERSION, McrsBoard, McrsCap, McrsRole, McrsSub } from "./protocol/mcrs.js";
import { MeshSession, type PeerDataDelivery } from "./session.js";
import { BaseTransport } from "./transport.js";

const SELF = fromHex("a0a1a2a3a4a5a6a7a8a9aaabacadaeafb0b1b2b3b4b5b6b7b8b9babbbcbdbebf");
const BOB = fromHex("0102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f20");
const BOB_KEY = toHex(BOB);
const CAROL = new Uint8Array(32).fill(0xcc);
const APP_ID = 0x0103;

function contactFrame(key: Uint8Array, name: string, outPathLen: number, outPathHex = ""): Uint8Array {
  const pathBytes = outPathHex ? fromHex(outPathHex) : new Uint8Array(0);
  const padded = new Uint8Array(64);
  padded.set(pathBytes.subarray(0, 64));
  return new ByteWriter()
    .u8(Resp.Contact)
    .bytes(key)
    .u8(AdvType.Chat)
    .u8(0)
    .u8(outPathLen)
    .bytes(padded)
    .fixedString(name, 32)
    .u32(1_700_000_000)
    .i32(0)
    .i32(0)
    .u32(10)
    .toBytes();
}

function mcrsInfoPayload(caps: number): Uint8Array {
  const ver = new TextEncoder().encode("0.9.0");
  return new ByteWriter()
    .u8(McrsSub.Info)
    .u8(MCRS_VERSION)
    .u8(McrsBoard.HeltecV4)
    .u8(McrsRole.Companion)
    .u32(200)
    .u32(caps)
    .u8(ver.length)
    .bytes(ver)
    .toBytes();
}

interface RecordedPeerTx {
  attempt: number;
  timestamp: number;
  appId: number;
  payload: Uint8Array;
  flood: boolean;
  ackTag: number;
}

class PeerDataRadio extends BaseTransport {
  readonly kind = "ble" as const;
  readonly label = "MeshCore-peerdata-test";
  sent: Uint8Array[] = [];
  peerTx: RecordedPeerTx[] = [];
  resetPathCalls = 0;
  outPathLen: number;
  outPathHex: string;
  estTimeoutDirectMs = 10;
  estTimeoutFloodMs = 15;
  nextAck = 0x20000001;
  incomingPeerFrames: Uint8Array[] = [];

  constructor(outPathLen = 0x41, outPathHex = "9185") {
    super();
    this.outPathLen = outPathLen;
    this.outPathHex = outPathHex;
  }

  protected async shutdown(): Promise<void> {}

  pushFrame(frame: Uint8Array): void {
    this.emitFrame(frame);
  }

  pushAck(ackTag: number): void {
    this.emitFrame(new ByteWriter().u8(Push.SendConfirmed).u32(ackTag).u32(120).toBytes());
  }

  pushIncomingPeerData(payload: Uint8Array, timestamp = 1_700_000_100): void {
    const frame = new ByteWriter()
      .u8(Resp.Mcrs)
      .u8(McrsSub.SyncPeerData)
      .i8(40)
      .bytes(BOB.subarray(0, 6))
      .u8(0xff)
      .u32(timestamp)
      .u16(APP_ID)
      .u8(payload.length)
      .bytes(payload)
      .toBytes();
    this.incomingPeerFrames.push(frame);
    this.emitFrame(new Uint8Array([Push.Mcrs, McrsSub.PeerDataWaiting]));
  }

  pushLogRx(rawBytesLen: number): void {
    const raw = new Uint8Array(rawBytesLen);
    raw[0] = 0x05; // flood TxtMsg
    this.emitFrame(new ByteWriter().u8(Push.LogRxData).i8(20).i8(-90).bytes(raw).toBytes());
  }

  async send(frame: Uint8Array): Promise<void> {
    this.sent.push(frame);
    const replies = this.answer(frame);
    queueMicrotask(() => {
      for (const r of replies) this.emitFrame(r);
    });
  }

  private answer(frame: Uint8Array): Uint8Array[] {
    switch (frame[0]) {
      case Cmd.DeviceQuery:
        return [
          new ByteWriter()
            .u8(Resp.DeviceInfo)
            .u8(14)
            .u8(50)
            .u8(2)
            .u32(0)
            .fixedString("d", 12)
            .fixedString("m", 40)
            .fixedString("v1.18.0-rs", 20)
            .toBytes(),
        ];
      case Cmd.Mcrs: {
        const sub = frame[1];
        if (sub === McrsSub.Info) {
          return [new ByteWriter().u8(Resp.Mcrs).bytes(mcrsInfoPayload(McrsCap.PeerData)).toBytes()];
        }
        if (sub === McrsSub.SyncPeerData) {
          const next = this.incomingPeerFrames.shift();
          return [next ?? new Uint8Array([Resp.Mcrs, McrsSub.SyncPeerData])];
        }
        if (sub === McrsSub.SendPeerData) {
          const attempt = frame[2]!;
          const timestamp =
            frame[3]! | (frame[4]! << 8) | (frame[5]! << 16) | ((frame[6]! << 24) >>> 0);
          const appId = frame[13]! | (frame[14]! << 8);
          const payload = frame.slice(15);
          const flood = this.outPathLen === OUT_PATH_UNKNOWN;
          const ackTag = this.nextAck++;
          const est = flood ? this.estTimeoutFloodMs : this.estTimeoutDirectMs;
          this.peerTx.push({ attempt, timestamp, appId, payload, flood, ackTag });
          return [
            new ByteWriter()
              .u8(Resp.Mcrs)
              .u8(McrsSub.SendPeerData)
              .u8(flood ? 1 : 0)
              .u32(ackTag)
              .u32(est)
              .toBytes(),
          ];
        }
        return [new Uint8Array([Resp.Err, ErrCode.UnsupportedCmd])];
      }
      case Cmd.AppStart:
        return [
          new ByteWriter()
            .u8(Resp.SelfInfo)
            .u8(1)
            .i8(22)
            .i8(22)
            .bytes(SELF)
            .i32(0)
            .i32(0)
            .u8(0)
            .u8(0)
            .u8(0)
            .u8(0)
            .u32(869_161)
            .u32(62_500)
            .u8(7)
            .u8(7)
            .string("Me")
            .toBytes(),
        ];
      case Cmd.GetDeviceTime:
        return [new ByteWriter().u8(Resp.CurrTime).u32(1_700_000_000).toBytes()];
      case Cmd.SetDeviceTime:
      case Cmd.AddUpdateContact:
        return [new Uint8Array([Resp.Ok])];
      case Cmd.GetContacts:
        return [
          new ByteWriter().u8(Resp.ContactsStart).u32(2).toBytes(),
          contactFrame(BOB, "Bob", this.outPathLen, this.outPathHex),
          contactFrame(CAROL, "Carol", this.outPathLen, this.outPathHex),
          new ByteWriter().u8(Resp.EndOfContacts).u32(10).toBytes(),
        ];
      case Cmd.GetContactByKey:
        return [contactFrame(BOB, "Bob", this.outPathLen, this.outPathHex)];
      case Cmd.GetChannel:
        return [
          new ByteWriter()
            .u8(Resp.ChannelInfo)
            .u8(frame[1]!)
            .fixedString(frame[1] === 0 ? "Public" : "", 32)
            .zeros(16)
            .toBytes(),
        ];
      case Cmd.SyncNextMessage:
        return [new Uint8Array([Resp.NoMoreMessages])];
      case Cmd.GetBattAndStorage:
        return [new ByteWriter().u8(Resp.BattAndStorage).u16(4100).u32(1).u32(2).toBytes()];
      case Cmd.ResetPath:
        this.resetPathCalls += 1;
        this.outPathLen = OUT_PATH_UNKNOWN;
        this.outPathHex = "";
        return [new Uint8Array([Resp.Ok])];
      default:
        return [new Uint8Array([Resp.Err, ErrCode.UnsupportedCmd])];
    }
  }
}

const sleep = (ms: number) => new Promise((r) => setTimeout(r, ms));

test("two contacts cannot spend the same TX slot before the first local reply", async () => {
  const radio = new PeerDataRadio(0, "");
  const session = new MeshSession({ peerData: { maxPacketsPerWindow: 1 } });
  await session.connect(radio);
  try {
    const first = session.sendPeerData(BOB_KEY, 0x0100, Uint8Array.of(1));
    const second = session.sendPeerData(toHex(CAROL), 0x0101, Uint8Array.of(2));
    const [a, b] = await Promise.all([first, second]);
    assert.equal(a.queued, false);
    assert.equal(b.queued, true);
    radio.pushAck(a.ackTag);
    await sleep(350);
    assert.equal(radio.peerTx.length, 1);
  } finally {
    await session.disconnect();
  }
});

test("sendPeerData serializes packets FIFO (in-flight = 1), deduplicates identical payloads, and coalesces replaceKey", async () => {
  const radio = new PeerDataRadio(0x41, "9185");
  const session = new MeshSession({
    peerData: {
      minDirectTimeoutMs: 500,
      jitterFraction: 0,
      maxPacketsPerWindow: 20,
      maxAirtimeFraction: 1,
    },
  });
  await session.connect(radio);
  const events: PeerDataDelivery[] = [];
  session.onPeerDataDelivery((ev) => events.push(ev));

  // Fire 3 packets simultaneously without waiting for ACK.
  const p1 = await session.sendPeerData(BOB_KEY, APP_ID, new Uint8Array([1, 1]));
  const p1Dup = await session.sendPeerData(BOB_KEY, APP_ID, new Uint8Array([1, 1]));
  const p2 = await session.sendPeerData(BOB_KEY, APP_ID, new Uint8Array([2, 1]), { replaceKey: "sync" });
  const p2Replaced = await session.sendPeerData(BOB_KEY, APP_ID, new Uint8Array([2, 2]), { replaceKey: "sync" });
  const p3 = await session.sendPeerData(BOB_KEY, APP_ID, new Uint8Array([3, 1]));

  assert.equal(p1.queued, false);
  assert.equal(p1Dup.coalesced, true);
  assert.equal(p1Dup.packetId, p1.packetId);
  assert.equal(p2.queued, true);
  assert.equal(p2Replaced.queued, true);
  assert.equal(p3.queued, true);

  // Only packet 1 was transmitted to the radio; packets 2 and 3 wait in FIFO order.
  assert.equal(radio.peerTx.length, 1);
  assert.deepEqual(Array.from(radio.peerTx[0]!.payload), [1, 1]);
  assert.ok(events.some((e) => e.packetId === p2.packetId && e.status === "replaced"));

  // ACK packet 1 -> packet 2 (replaced version [2, 2]) transmits next, never [2, 1].
  radio.pushAck(radio.peerTx[0]!.ackTag);
  await sleep(15);
  assert.equal(radio.peerTx.length, 2);
  assert.deepEqual(Array.from(radio.peerTx[1]!.payload), [2, 2]);

  // ACK packet 2 -> packet 3 transmits next.
  radio.pushAck(radio.peerTx[1]!.ackTag);
  await sleep(15);
  assert.equal(radio.peerTx.length, 3);
  assert.deepEqual(Array.from(radio.peerTx[2]!.payload), [3, 1]);

  radio.pushAck(radio.peerTx[2]!.ackTag);
  await sleep(10);
  assert.equal(session.peerDataRouteStatus(BOB_KEY)?.queuedCount, 0);
  await session.disconnect();
});

test("sendPeerData enforces automatic RX->TX turnaround delay for synchronous auto-replies", async () => {
  const radio = new PeerDataRadio(0x41, "9185");
  const session = new MeshSession({
    peerData: {
      rxTurnaroundMs: 60,
      minDirectTimeoutMs: 500,
      jitterFraction: 0,
      maxPacketsPerWindow: 20,
      maxAirtimeFraction: 1,
    },
  });
  await session.connect(radio);
  const events: PeerDataDelivery[] = [];
  session.onPeerDataDelivery((ev) => events.push(ev));

  let replyResult: { packetId: string; queued?: boolean } | null = null;
  session.onPeerData(() => {
    void session.sendPeerData(BOB_KEY, APP_ID, new Uint8Array([6, 42])).then((r) => {
      replyResult = r;
    });
  });

  // Incoming packet triggers synchronous auto-reply inside listener.
  radio.pushIncomingPeerData(new Uint8Array([5, 42]));
  await sleep(20);

  // Reply must be deferred (not sent immediately) so firmware ACK doesn't collide.
  assert.ok(replyResult !== null);
  assert.equal((replyResult as { queued?: boolean }).queued, true);
  assert.equal(radio.peerTx.length, 0);
  assert.ok(events.some((e) => e.status === "deferred" && e.reason === "turnaround"));

  // After turnaround elapses, the auto-reply transmits automatically.
  await sleep(70);
  assert.equal(radio.peerTx.length, 1);
  assert.deepEqual(Array.from(radio.peerTx[0]!.payload), [6, 42]);

  await session.disconnect();
});

test("sendPeerData refuses oversized flood payloads, preserves manual routes, and caps flood discovery to 1 per cooldown", async () => {
  // 1. Oversized payload on a flood route is refused immediately.
  const floodRadio = new PeerDataRadio(OUT_PATH_UNKNOWN, "");
  const s1 = new MeshSession({
    peerData: {
      maxFloodPayloadBytes: 64,
      floodCooldownMs: 200,
      minFloodTimeoutMs: 30,
      jitterFraction: 0,
      maxPacketsPerWindow: 20,
      maxAirtimeFraction: 1,
    },
  });
  await s1.connect(floodRadio);
  await assert.rejects(
    () => s1.sendPeerData(BOB_KEY, APP_ID, new Uint8Array(100)),
    /payload too large for flood/i,
  );
  assert.equal(floodRadio.peerTx.length, 0);

  // Small payload on flood route sends ONCE and NEVER fires a second back-to-back flood.
  const ev1: PeerDataDelivery[] = [];
  s1.onPeerDataDelivery((e) => ev1.push(e));
  await s1.sendPeerData(BOB_KEY, APP_ID, new Uint8Array([10, 1, 2]));
  await sleep(80);
  assert.equal(floodRadio.peerTx.length, 1, "must never fire a 2nd back-to-back flood");
  assert.equal(floodRadio.peerTx[0]!.flood, true);
  assert.ok(ev1.some((e) => e.status === "unconfirmed"));

  // A second packet within floodCooldownMs is deferred until either cooldown expires or a direct route arrives.
  const pAfter = await s1.sendPeerData(BOB_KEY, APP_ID, new Uint8Array([10, 1, 3]));
  assert.equal(pAfter.queued, true);
  assert.equal(floodRadio.peerTx.length, 1);
  assert.ok(ev1.some((e) => e.packetId === pAfter.packetId && e.status === "deferred" && e.reason === "flood_cooldown"));

  // When a direct route arrives via pathUpdated, the deferred packet wakes up and sends direct immediately!
  floodRadio.outPathLen = 0x41;
  floodRadio.outPathHex = "9185";
  floodRadio.pushFrame(new ByteWriter().u8(Push.PathUpdated).bytes(BOB).toBytes());
  await sleep(30);
  assert.equal(floodRadio.peerTx.length, 2);
  assert.equal(floodRadio.peerTx[1]!.flood, false);
  await s1.disconnect();

  // 2. Manual route is NEVER reset on retries.
  const manualRadio = new PeerDataRadio(0x41, "9185");
  const s2 = new MeshSession({
    peerData: {
      minDirectTimeoutMs: 20,
      backoffMs: [25, 25],
      jitterFraction: 0,
      floodCooldownMs: 5_000,
      maxPacketsPerWindow: 20,
      maxAirtimeFraction: 1,
    },
  });
  await s2.connect(manualRadio);
  await s2.setRoute(BOB_KEY, ["9185"]);
  assert.equal(s2.routeSetByHand(BOB_KEY), true);
  assert.equal(s2.peerDataRouteStatus(BOB_KEY)?.manual, true);

  await s2.sendPeerData(BOB_KEY, APP_ID, new Uint8Array([5, 9]));
  await sleep(160);
  assert.equal(manualRadio.resetPathCalls, 0, "manual route must never be reset");
  assert.ok(manualRadio.peerTx.every((t) => !t.flood), "manual route must stay direct on all retries");
  await s2.disconnect();

  // 3. Automatic direct route does 2 direct tries, then at most 1 path discovery flood (never 2 floods).
  const autoRadio = new PeerDataRadio(0x41, "9185");
  const s3 = new MeshSession({
    peerData: {
      minDirectTimeoutMs: 20,
      minFloodTimeoutMs: 25,
      backoffMs: [25, 25],
      jitterFraction: 0,
      floodCooldownMs: 5_000,
      maxPacketsPerWindow: 20,
      maxAirtimeFraction: 1,
    },
  });
  await s3.connect(autoRadio);
  await s3.sendPeerData(BOB_KEY, APP_ID, new Uint8Array([5, 7]));
  await sleep(160);
  assert.equal(autoRadio.resetPathCalls, 1, "exactly one path discovery resetPath");
  assert.equal(autoRadio.peerTx.length, 3, "2 direct tries + 1 path-discovery flood, then stop");
  assert.deepEqual(
    autoRadio.peerTx.map((t) => t.flood),
    [false, false, true],
  );
  await s3.disconnect();
});

test("sendPeerData defers when logRxData shows heavy channel traffic", async () => {
  const radio = new PeerDataRadio(0x41, "9185");
  const session = new MeshSession({
    peerData: {
      rxBusyWindowMs: 80,
      rxBusyMaxPackets: 3,
      rxBusyDeferMs: 40,
      minDirectTimeoutMs: 500,
      jitterFraction: 0,
      maxPacketsPerWindow: 20,
      maxAirtimeFraction: 1,
    },
  });
  await session.connect(radio);
  const events: PeerDataDelivery[] = [];
  session.onPeerDataDelivery((e) => events.push(e));

  // Simulate busy channel via logRxData pushes.
  radio.pushLogRx(40);
  radio.pushLogRx(40);
  radio.pushLogRx(40);
  assert.equal(session.peerDataRouteStatus(BOB_KEY)?.channelBusy, true);

  const handle = await session.sendPeerData(BOB_KEY, APP_ID, new Uint8Array([5, 11]));
  assert.equal(handle.queued, true);
  assert.equal(radio.peerTx.length, 0);
  assert.ok(events.some((e) => e.packetId === handle.packetId && e.status === "deferred" && e.reason === "channel_busy"));

  // Once the RX busy window expires, the queued packet transmits automatically.
  await sleep(140);
  assert.equal(radio.peerTx.length, 1);
  await session.disconnect();
});

test("cancelPeerData drops queued packets by replaceKey and disconnect fails pending packets cleanly", async () => {
  const radio = new PeerDataRadio(0x41, "9185");
  const session = new MeshSession({
    peerData: {
      minDirectTimeoutMs: 5_000,
      jitterFraction: 0,
      maxPacketsPerWindow: 20,
      maxAirtimeFraction: 1,
    },
  });
  await session.connect(radio);
  const events: PeerDataDelivery[] = [];
  session.onPeerDataDelivery((e) => events.push(e));

  const p1 = await session.sendPeerData(BOB_KEY, APP_ID, new Uint8Array([1, 1]));
  const pSync = await session.sendPeerData(BOB_KEY, APP_ID, new Uint8Array([10, 1]), { replaceKey: "sync" });
  const pMove = await session.sendPeerData(BOB_KEY, APP_ID, new Uint8Array([5, 2]));

  assert.equal(session.cancelPeerData(BOB_KEY, APP_ID, "sync"), 1);
  assert.ok(events.some((e) => e.packetId === pSync.packetId && e.status === "replaced"));
  assert.equal(session.peerDataRouteStatus(BOB_KEY)?.queuedCount, 2);

  await session.disconnect();
  assert.ok(events.some((e) => e.packetId === p1.packetId && e.status === "failed"));
  assert.ok(events.some((e) => e.packetId === pMove.packetId && e.status === "failed"));
  assert.equal(session.peerDataRouteStatus(BOB_KEY)?.queuedCount, 0);
});
