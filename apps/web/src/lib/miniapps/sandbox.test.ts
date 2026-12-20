import assert from "node:assert/strict";
import test from "node:test";
import type { HostRpcMessage } from "@ommesh/miniapp-sdk";
import { buildSandboxDoc, createHostBridge, type HostBridge } from "./sandbox.js";
import { chessPackage } from "./chessBundle.js";
import { grantPeerToApp } from "./store.js";

test("buildSandboxDoc injects mobile keyboard viewport meta, anti-zoom rule and safe-area tokens", () => {
  const html = buildSandboxDoc(
    chessPackage,
    {
      id: "one-dark",
      appearance: "dark",
      textScale: 1,
      tokens: { bg: "#282c33", text: "#abb2bf" },
    },
    {
      width: 390,
      height: 700,
      safeBottom: 34,
      safeLeft: 0,
      safeRight: 0,
      keyboardHeight: 0,
      keyboardOpen: false,
      mobile: true,
    },
  );
  assert.match(html, /interactive-widget=resizes-content/);
  assert.match(html, /viewport-fit=cover/);
  assert.match(html, /--safe-bottom:\s*34px/);
  assert.match(html, /--keyboard-height:\s*0px/);
  assert.match(html, /data-mobile="1"/);
  assert.match(html, /font-size:\s*max\(16px/);
});

test("buildSandboxDoc injects inline SDK bridge with routeStatus, replaceKey, directOnly and peer change hooks", () => {
  const html = buildSandboxDoc(chessPackage, {
    id: "one-dark",
    appearance: "dark",
    tokens: { bg: "#282c33", text: "#abb2bf" },
  });
  assert.match(html, /method:\s*"transport\.routeStatus"/);
  assert.match(html, /req\.replaceKey\s*=\s*options\.replaceKey/);
  assert.match(html, /req\.directOnly\s*=\s*options\.directOnly/);
  assert.match(html, /onChange:\s*function/);
});

test("send resolves before its first deferral, even with overlapping sends and a failure", { timeout: 3000 }, async (t) => {
  const peerPrefix = "112233445566";
  grantPeerToApp(chessPackage.manifest.id, peerPrefix);
  let release!: () => void;
  const slow = new Promise<void>((resolve) => { release = resolve; });
  const bridge: HostBridge = createHostBridge({
    pkg: chessPackage,
    radioKey: () => "test",
    getContext: () => ({
      appId: chessPackage.manifest.appId, self: null, locale: "en", initialActivityId: null, grantedPeers: [],
      theme: { id: "test", appearance: "dark", tokens: {} },
      radio: { connected: true, supportsPeerData: true, maxPayloadBytes: 150 },
    }),
    listGrantedPeers: () => [],
    pickPeer: async () => null,
    notify() {},
    onClose() {},
    sendPeerData: async (_, bytes) => {
      const packetId = String(bytes[0]);
      bridge.sendDelivery({ packetId, peerPrefix, attempt: 0, status: "deferred", retryAfterMs: 12000 });
      if (packetId === "1") await slow;
      if (packetId === "3") throw new Error("failed");
      return { packetId, queued: true, flood: false, estTimeoutMs: 6000 };
    },
  });
  const original = Object.getOwnPropertyDescriptor(globalThis, "window");
  const host = new EventTarget();
  Object.defineProperty(globalThis, "window", { value: host, configurable: true });
  let port!: MessagePort;
  const source = { postMessage(_msg: unknown, _origin: string, ports: MessagePort[]) { port = ports[0]!; } };
  const detach = bridge.attach({ contentWindow: source } as unknown as HTMLIFrameElement);
  t.after(() => {
    port?.close();
    detach();
    bridge.destroy();
    if (original) Object.defineProperty(globalThis, "window", original);
    else Reflect.deleteProperty(globalThis, "window");
  });
  host.dispatchEvent(Object.assign(new Event("message"), { source, data: { type: "ommesh:ready" } }));
  const seen: string[] = [];
  await new Promise<void>((done) => {
    port.onmessage = ({ data }: MessageEvent<HostRpcMessage>) => {
      if (data.type === "event:delivery") seen.push(`${data.update.packetId}:${data.update.retryAfterMs}`);
      if (data.type === "rpc:result" || data.type === "rpc:error") {
        if (data.id === 4) return done(); // Barrier after the slow send settles.
        seen.push(`${data.type}:${data.id}`);
        if (data.id === 3) {
          release();
          port.postMessage({ id: 4, method: "peers.list" });
        }
      }
    };
    for (const id of [1, 2, 3]) {
      port.postMessage({ id, method: "transport.send", peerPrefix, payload: Uint8Array.of(id) });
    }
  });
  assert.deepEqual(seen, ["rpc:result:2", "2:12000", "rpc:error:3", "rpc:result:1", "1:12000"]);
});
