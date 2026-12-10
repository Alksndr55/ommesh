import { test } from "node:test";
import assert from "node:assert/strict";
import type { Connector, FoundDevice, RememberedLink } from "../transports/types.js";
import { demoConnector } from "../transports/demo.js";
import { connectWith, getLink } from "./link.js";
import { getNav, openConversation } from "./nav.js";
import {
  closeAddRadio,
  disconnectAllRadios,
  disconnectSlot,
  findConnectedSlot,
  getActiveSlot,
  getRadiosSnapshot,
  getSlots,
  MAX_RADIOS,
  normalizeSavedRadios,
  openAddRadio,
  switchToNextSlot,
  switchToSlot,
} from "./radios.js";
import { session } from "./session.js";

function namedDemoConnector(id: string): Connector {
  return {
    ...demoConnector,
    id,
    connect: async (device) => {
      const transport = await demoConnector.connect(device);
      return transport;
    },
  };
}

const device = (id: string, name: string): FoundDevice => ({ id, name, detail: null, rssi: null });

test("normalizeSavedRadios deduplicates, filters demo, and caps at MAX_RADIOS", () => {
  const link = (connectorId: string, id: string, name: string): RememberedLink => ({
    connectorId,
    device: device(id, name),
  });
  const result = normalizeSavedRadios([
    link("cap-ble", "aa:bb:cc:01", "Pocket"),
    link("cap-ble", "AA:BB:CC:01", "Pocket Duplicate"),
    link("demo", "demo", "MeshCore-demo"),
    link("cap-tcp", "192.168.1.40:5000", "Home 868"),
    link("cap-tcp", "10.8.0.14:5000", "Dacha"),
    link("cap-tcp", "10.8.0.15:5000", "Roof"),
    link("cap-tcp", "10.8.0.16:5000", "Overflow"),
  ]);
  assert.equal(result.length, MAX_RADIOS);
  assert.equal(result[0]!.device.id, "aa:bb:cc:01");
  assert.equal(result[1]!.device.id, "192.168.1.40:5000");
  assert.ok(result.every((r) => r.connectorId !== "demo"));
});

test("connecting two radios simultaneously keeps both alive, switches facade, isolates nav, and disconnects individually", async (t) => {
  t.after(async () => {
    await disconnectAllRadios();
  });

  // Connect first radio via custom connector #1.
  const connA = namedDemoConnector("test-ble-a");
  await connectWith(connA, device("dev-a", "Radio A"));
  const slotA = getActiveSlot();
  assert.equal(getSlots().length, 1);
  assert.equal(getLink().phase, "connected");

  // Open a conversation on Slot A so we can verify per-slot Nav isolation.
  openConversation("ch:0");
  assert.equal(getNav().stacks.chats[0]?.kind, "chat");

  // Enter addMode and verify active slot stays connected while addMode is open.
  openAddRadio();
  assert.equal(getRadiosSnapshot().adding, true);
  assert.equal(getLink().phase, "idle");
  assert.equal(findConnectedSlot("test-ble-a", "dev-a")?.id, slotA.id);

  // Connecting a duplicate transport switches straight back to Slot A and exits addMode.
  await connectWith(connA, device("dev-a", "Radio A"));
  assert.equal(getRadiosSnapshot().adding, false);
  assert.equal(getActiveSlot().id, slotA.id);

  // Now open addMode and cancel without connecting: Slot A remains intact.
  openAddRadio();
  closeAddRadio();
  assert.equal(getRadiosSnapshot().adding, false);
  assert.equal(getSlots().length, 1);
  assert.equal(slotA.link.getState().phase, "connected");

  // Track active-following session.subscribe notifications across switch.
  let subFires = 0;
  const stopSub = session.subscribe(() => {
    subFires++;
  });

  // Connect second radio with the same physical key (handover from test-ble-a to test-tcp-b).
  const connB = namedDemoConnector("test-tcp-b");
  openAddRadio();
  await connectWith(connB, device("192.168.1.40:5000", "Radio B"));
  assert.equal(getRadiosSnapshot().adding, false);
  assert.equal(getSlots().length, 1);
  assert.notEqual(getActiveSlot().id, slotA.id);
  assert.equal(getActiveSlot().link.getState().target?.connectorId, "test-tcp-b");
  assert.ok(subFires > 0);
  // New slot starts with a fresh navigation stack.
  assert.equal(getNav().stacks.chats.length, 0);

  // Now simulate two distinct physical radios (different radioKeys) running simultaneously!
  const slotB = getActiveSlot();
  openConversation("ch:0");
  // Give Slot B a distinct radioKey before connecting Slot C so both stay connected simultaneously.
  const origGetState = slotB.session.getState.bind(slotB.session);
  const patchedGetState = () => {
    const s = origGetState();
    return s.self ? { ...s, self: { ...s.self, key: "aa".repeat(32), name: "Home 868" } } : s;
  };
  slotB.session.getState = patchedGetState;

  const connC = namedDemoConnector("test-ble-c");
  openAddRadio();
  await connectWith(connC, device("dev-c", "Pocket 433"));
  const slotC = getActiveSlot();
  assert.equal(getRadiosSnapshot().adding, false);
  assert.equal(getSlots().length, 2);
  assert.notEqual(slotC.id, slotB.id);
  assert.equal(getNav().stacks.chats.length, 0);

  // Cycle back to Slot B: its saved conversation stack ("ch:0") is restored and Slot C stays connected!
  assert.equal(switchToNextSlot(), true);
  assert.equal(getActiveSlot().id, slotB.id);
  assert.equal(getNav().stacks.chats[0]?.kind, "chat");
  assert.equal(slotC.link.getState().phase, "connected");

  // Switch back to Slot C explicitly and disconnect only Slot C; Slot B remains active and connected.
  assert.equal(switchToSlot(slotC.id), true);
  assert.equal(getActiveSlot().id, slotC.id);
  await disconnectSlot(slotC.id);
  assert.equal(getSlots().length, 1);
  assert.equal(getActiveSlot().id, slotB.id);
  assert.equal(slotB.link.getState().phase, "connected");

  stopSub();
  await disconnectSlot(slotB.id);
  assert.equal(getSlots().length, 1);
  assert.equal(getLink().phase, "idle");
});
