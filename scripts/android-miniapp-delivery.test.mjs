import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { test } from "node:test";
import { runInNewContext } from "node:vm";

test("Android mini-app delivers an early deferral after await send() without blocking other peers", async () => {
  const source = readFileSync(new URL(
    "../apps/android/app/src/main/java/dev/cm4ker/meshnet/app/ui/screens/MiniAppsScreens.kt",
    import.meta.url), "utf8");
  const script = source.match(/val sdkShim = """\s*<script>([\s\S]*?)<\/script>/)[1];
  let requestId, packetId;
  const window = { OmmeshNative: { sendPeerData(id) { requestId = id; } } };
  const document = { documentElement: { dataset: {}, style: { setProperty() {} } } };
  runInNewContext(script.replace("$initialCtxJson", '{"viewport":{}}'), { window, document, btoa, setTimeout, clearTimeout });

  const host = window.__ommeshHost;
  const { transport } = window.ommesh;
  const events = [];
  transport.onDelivery(update => events.push([packetId, update]));
  const deferred = { packetId: "pd-1", peerPrefix: "aaaaaaaaaaaa", status: "deferred", attempt: 0,
    reason: "airtime_budget", retryAfterMs: 12000 };
  const other = { ...deferred, packetId: "pd-2", peerPrefix: "bbbbbbbbbbbb" };
  const sent = { packetId: deferred.packetId, peerPrefix: deferred.peerPrefix, status: "sent" };
  const result = transport.send(deferred.peerPrefix, [1, 2]);
  host.onDelivery(deferred);
  host.onDelivery(other);
  assert.deepEqual(events, [[undefined, other]]);
  host.resolveSend(requestId, { packetId: deferred.packetId, queued: true }, null);
  packetId = (await result).packetId;
  host.onDelivery(sent);
  await new Promise(resolve => setTimeout(resolve, 0));
  assert.deepEqual(events, [[undefined, other], ["pd-1", deferred], ["pd-1", sent]]);
});
