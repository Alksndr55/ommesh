import assert from "node:assert/strict";
import { test } from "node:test";
import { spawnSync } from "node:child_process";
import { accessSync, constants, copyFileSync, mkdtempSync, mkdirSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";

const dev = new URL("../apps/android/dev.mjs", import.meta.url);

test("the native Gradle wrapper is executable from a clean Unix checkout", { skip: process.platform === "win32" }, () => {
  accessSync(new URL("../apps/android/gradlew", import.meta.url), constants.X_OK);
});

test("install and launch report separate results, including am's status on exit 0", { skip: process.platform === "win32" }, (t) => {
  const dir = mkdtempSync(join(tmpdir(), "ommesh-dev-launch-"));
  t.after(() => rmSync(dir, { recursive: true, force: true }));
  const bin = join(dir, "platform-tools");
  mkdirSync(bin);
  copyFileSync(dev, join(dir, "dev.mjs"));
  writeFileSync(join(dir, "gradlew"), "#!/bin/sh\nexit 0\n", { mode: 0o755 });
  writeFileSync(join(bin, "adb"), `#!/bin/sh
case "$*" in
  'devices') printf 'List of devices attached\\nfixture device\\n';;
  *getprop*) echo arm64-v8a;;
  *'install -r '*) echo Success;;
  *'am start '*) printf 'Status: %s\\n' "$LAUNCH_RESULT"; exit "$LAUNCH_CODE";;
  *) exit 2;;
esac\n`, { mode: 0o755 });
  const run = (status, code, args = []) => spawnSync(process.execPath, [join(dir, "dev.mjs"), ...args], {
    encoding: "utf8", env: { ...process.env, ANDROID_HOME: dir, LAUNCH_RESULT: status, LAUNCH_CODE: String(code) },
  });
  const good = run("ok", 0);
  assert.equal(good.status, 0);
  assert.match(good.stdout, /Ready on fixture/);
  for (const result of [run("error", 1), run("timeout", 0)]) {
    assert.equal(result.status, 1);
    assert.doesNotMatch(result.stdout, /Ready on fixture/);
    assert.match(result.stderr, /installed.*launch/i);
  }
  assert.equal(run("error", 1, ["--no-launch"]).status, 0);
});
