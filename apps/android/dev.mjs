#!/usr/bin/env node
// Fast local dev loop for apps/android: single-ABI debug Rust, Gradle config cache,
// optional skip-Rust for UI-only edits, automatic ADB install & launch, and --watch mode.

import { spawn, spawnSync, execFileSync } from "node:child_process";
import { existsSync, readdirSync, watch } from "node:fs";
import { dirname, join, resolve } from "node:path";
import { fileURLToPath } from "node:url";

const __dirname = dirname(fileURLToPath(import.meta.url));
const androidDir = __dirname;
const repoRoot = resolve(androidDir, "../..");
const cratesDir = join(repoRoot, "crates");
const androidSrcDir = join(androidDir, "app", "src", "main");
const debugApkPath = join(androidDir, "app", "build", "outputs", "apk", "debug", "app-debug.apk");
const APP_COMPONENT = "dev.cm4ker.meshnet/dev.cm4ker.meshnet.app.MainActivity";

function printHelp() {
  console.log(`Usage: node apps/android/dev.mjs [options]

Fast local build / install / watch loop for the native Android app.
CI keeps using default Gradle settings (all 3 ABIs, release Rust).

Options:
  --watch         Rebuild, install and relaunch automatically on file changes
  --skip-rust     Skip Rust build & UniFFI bindgen when .so + bindings already exist
  --release-rust  Build Rust with --release instead of faster debug profile
  --build-only    Only run assembleDebug (do not install or launch via adb)
  --no-launch     Install APK via adb, but do not launch MainActivity
  --abi <abi>     Override target ABI (default: auto-detected from adb, else arm64-v8a)
  --serial <id>   Target a specific adb device serial
  -h, --help      Show this help
`);
}

function parseArgs(argv) {
  const opts = {
    watch: false,
    skipRust: false,
    releaseRust: false,
    buildOnly: false,
    noLaunch: false,
    abi: null,
    serial: null,
  };
  for (let i = 0; i < argv.length; i++) {
    const arg = argv[i];
    if (arg === "--watch" || arg === "-w") opts.watch = true;
    else if (arg === "--skip-rust") opts.skipRust = true;
    else if (arg === "--release-rust") opts.releaseRust = true;
    else if (arg === "--build-only") opts.buildOnly = true;
    else if (arg === "--no-launch") opts.noLaunch = true;
    else if (arg === "--abi") opts.abi = argv[++i] || null;
    else if (arg === "--serial" || arg === "-s") opts.serial = argv[++i] || null;
    else if (arg === "--help" || arg === "-h") {
      printHelp();
      process.exit(0);
    } else {
      console.error(`Unknown argument: ${arg}`);
      printHelp();
      process.exit(1);
    }
  }
  return opts;
}

function findAdb() {
  const candidates = [];
  const exe = process.platform === "win32" ? "adb.exe" : "adb";
  if (process.env.ANDROID_HOME) candidates.push(join(process.env.ANDROID_HOME, "platform-tools", exe));
  if (process.env.ANDROID_SDK_ROOT) candidates.push(join(process.env.ANDROID_SDK_ROOT, "platform-tools", exe));
  if (process.platform === "win32" && process.env.LOCALAPPDATA) {
    candidates.push(join(process.env.LOCALAPPDATA, "Android", "Sdk", "platform-tools", exe));
  }
  for (const candidate of candidates) {
    if (existsSync(candidate)) return candidate;
  }
  return exe;
}

function adbArgs(serial, args) {
  return serial ? ["-s", serial, ...args] : args;
}

function detectDevice(adb, preferredSerial) {
  try {
    const out = execFileSync(adb, ["devices"], { encoding: "utf8", stdio: ["ignore", "pipe", "pipe"] });
    const devices = out
      .split(/\r?\n/)
      .slice(1)
      .map((line) => line.trim().split(/\s+/))
      .filter((parts) => parts.length >= 2 && parts[1] === "device")
      .map((parts) => parts[0]);
    if (devices.length === 0) return null;
    if (preferredSerial) {
      if (!devices.includes(preferredSerial)) {
        throw new Error(`Device ${preferredSerial} not found. Connected: ${devices.join(", ")}`);
      }
      return preferredSerial;
    }
    return devices[0];
  } catch (err) {
    if (preferredSerial) throw err;
    return null;
  }
}

function detectAbi(adb, serial) {
  if (!serial) return "arm64-v8a";
  try {
    const abi = execFileSync(adb, adbArgs(serial, ["shell", "getprop", "ro.product.cpu.abi"]), {
      encoding: "utf8",
      stdio: ["ignore", "pipe", "pipe"],
    }).trim();
    if (abi === "arm64-v8a" || abi === "armeabi-v7a" || abi === "x86_64") {
      return abi;
    }
  } catch {
    // Fall back to arm64-v8a.
  }
  return "arm64-v8a";
}

function resolveJavaHome() {
  const current = process.env.JAVA_HOME;
  const javaBin = process.platform === "win32" ? "java.exe" : "java";
  if (current && existsSync(join(current, "bin", javaBin))) {
    return current;
  }
  if (process.platform === "win32") {
    const fixedCandidates = [
      "C:\\Program Files\\Android\\Android Studio\\jbr",
      process.env.LOCALAPPDATA && join(process.env.LOCALAPPDATA, "Programs", "Android Studio", "jbr"),
    ].filter(Boolean);
    const parentDirs = [
      "C:\\Program Files\\Microsoft",
      "C:\\Program Files\\Eclipse Adoptium",
      "C:\\Program Files\\Java",
    ];
    for (const dir of parentDirs) {
      if (!existsSync(dir)) continue;
      try {
        const entries = readdirSync(dir)
          .filter((name) => /jdk[-_]?21/i.test(name))
          .sort()
          .reverse();
        for (const name of entries) {
          fixedCandidates.unshift(join(dir, name));
        }
      } catch {
        // Ignore unreadable dirs.
      }
    }
    for (const candidate of fixedCandidates) {
      if (existsSync(join(candidate, "bin", javaBin))) {
        return candidate;
      }
    }
  }
  return current || null;
}

function runCommand(cmd, args, cwd, extraEnv = {}) {
  return new Promise((resolvePromise) => {
    const env = { ...process.env, ...extraEnv };
    const isWinCmd = process.platform === "win32" && /\.(bat|cmd)$/i.test(cmd);
    const child = isWinCmd
      ? spawn("cmd.exe", ["/c", cmd, ...args], { cwd, env, stdio: "inherit" })
      : spawn(cmd, args, { cwd, env, stdio: "inherit" });
    child.on("close", (code) => resolvePromise(code ?? 1));
    child.on("error", (err) => {
      console.error(err.message);
      resolvePromise(1);
    });
  });
}

async function runCycle({ adb, serial, abi, skipRust, releaseRust, buildOnly, noLaunch }) {
  const start = Date.now();
  const gradlew = process.platform === "win32" ? join(androidDir, "gradlew.bat") : join(androidDir, "gradlew");
  const gradleArgs = [
    "assembleDebug",
    `-PrustAbis=${abi}`,
    `-PrustProfile=${releaseRust ? "release" : "debug"}`,
  ];
  if (skipRust) {
    gradleArgs.push("-PskipRust=true");
  }

  console.log(
    `\n[android-dev] Building debug APK (abi=${abi}, rust=${skipRust ? "skip" : releaseRust ? "release" : "debug"})...`
  );
  const javaHome = resolveJavaHome();
  const gradleEnv = javaHome ? { JAVA_HOME: javaHome } : {};
  const buildCode = await runCommand(gradlew, gradleArgs, androidDir, gradleEnv);
  if (buildCode !== 0) {
    console.error(`[android-dev] Build failed (exit ${buildCode}) after ${((Date.now() - start) / 1000).toFixed(1)}s`);
    return false;
  }

  if (buildOnly) {
    console.log(`[android-dev] Built ${debugApkPath} in ${((Date.now() - start) / 1000).toFixed(1)}s`);
    return true;
  }

  const activeSerial = serial || detectDevice(adb, null);
  if (!activeSerial) {
    console.warn(
      `[android-dev] Built in ${((Date.now() - start) / 1000).toFixed(1)}s, but no ADB device connected (skipping install).`
    );
    return true;
  }

  const installStart = Date.now();
  const installCode = await runCommand(adb, adbArgs(activeSerial, ["install", "-r", debugApkPath]), androidDir);
  if (installCode !== 0) {
    console.error(`[android-dev] adb install failed (exit ${installCode})`);
    return false;
  }

  if (!noLaunch) {
    const launch = spawnSync(adb, adbArgs(activeSerial, ["shell", "am", "start", "-W", "-n", APP_COMPONENT]), {
      cwd: androidDir, encoding: "utf8",
    });
    if (launch.stdout) process.stdout.write(launch.stdout);
    if (launch.stderr) process.stderr.write(launch.stderr);
    // am may return exit 0 even when it reports "Status: timeout".
    if (launch.error || launch.status !== 0 || !/^Status:\s*ok\s*$/im.test(launch.stdout ?? "")) {
      console.error(`[android-dev] APK installed on ${activeSerial}, but Activity launch was not confirmed.`);
      return false;
    }
  }

  const totalSec = ((Date.now() - start) / 1000).toFixed(1);
  const installSec = ((Date.now() - installStart) / 1000).toFixed(1);
  console.log(`[android-dev] Ready on ${activeSerial} in ${totalSec}s (install+launch ${installSec}s)`);
  return true;
}

async function main() {
  const opts = parseArgs(process.argv.slice(2));
  const adb = findAdb();
  const serial = opts.buildOnly ? null : detectDevice(adb, opts.serial);
  const abi = opts.abi || detectAbi(adb, serial);

  if (serial) {
    console.log(`[android-dev] Device: ${serial} (abi=${abi})`);
  } else if (!opts.buildOnly) {
    console.log(`[android-dev] No ADB device detected yet; building for abi=${abi}`);
  }

  const ok = await runCycle({ ...opts, adb, serial, abi });
  if (!opts.watch) {
    process.exit(ok ? 0 : 1);
  }

  console.log(`[android-dev] Watching ${androidSrcDir} and ${cratesDir} (Ctrl+C to stop)...`);
  let running = false;
  let pending = false;
  let pendingRust = false;
  let timer = null;

  const trigger = (rustChanged, fileLabel) => {
    if (rustChanged) pendingRust = true;
    if (timer) clearTimeout(timer);
    timer = setTimeout(async () => {
      timer = null;
      if (running) {
        pending = true;
        return;
      }
      do {
        pending = false;
        const needRust = pendingRust;
        pendingRust = false;
        running = true;
        console.log(`\n[android-dev] Change detected (${fileLabel})${needRust ? " [rust]" : " [ui-only]"}`);
        await runCycle({
          ...opts,
          adb,
          serial,
          abi,
          skipRust: needRust ? false : true,
        });
        running = false;
      } while (pending);
    }, 350);
  };

  const watchOptions = { recursive: true };
  watch(androidSrcDir, watchOptions, (_event, filename) => {
    if (!filename) return;
    if (!/\.(kt|java|xml|json|png|webp|ttf|otf)$/i.test(filename)) return;
    trigger(false, filename);
  });

  if (existsSync(cratesDir)) {
    watch(cratesDir, watchOptions, (_event, filename) => {
      if (!filename) return;
      if (filename.startsWith("target") || filename.includes("\\target\\") || filename.includes("/target/")) return;
      if (!/\.(rs|toml|udl)$/i.test(filename)) return;
      trigger(true, `crates/${filename}`);
    });
  }
}

main().catch((err) => {
  console.error(err);
  process.exit(1);
});
