#!/usr/bin/env node
/**
 * Automated Visual Parity Harness: compares apps/web (?demo) against
 * apps/android (dev.cm4ker.meshnet on connected ADB device).
 *
 * Usage:
 *   node scripts/parity.mjs [--theme catppuccin-mocha] [--screens connect,chats,chat_public,chat_alice,mesh,settings,settings_appearance] [--skip-web] [--skip-android]
 *
 * Output: .tmp/parity/<theme>/
 *   ref_<screen>.png      - Web reference (1080x2262, 360x754 @ 3x)
 *   nat_<screen>.png      - Native Android cropped below status bar (1080x2262)
 *   collage_<screen>.png  - Side-by-side [Reference | Native | Diff heatmap]
 *   report.json           - Ranked pixel-diff metrics (overall + header/body/bottom)
 */

import { execFileSync, spawn } from "node:child_process";
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { PNG } from "pngjs";
import sharp from "sharp";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const ROOT = path.resolve(__dirname, "..");

const args = process.argv.slice(2);
const flag = (name, fallback) => {
  const i = args.indexOf(name);
  return i >= 0 && args[i + 1] ? args[i + 1] : fallback;
};
const hasFlag = (name) => args.includes(name);

const THEME = flag("--theme", "catppuccin-mocha");
const LANG = flag("--lang", "ru").toLowerCase() === "en" ? "en" : "ru";
const IS_EN = LANG === "en";
const SCREENS = flag(
  "--screens",
  "connect,chats,chat_public,chat_alice,mesh,settings,settings_appearance",
).split(",");
const SKIP_WEB = hasFlag("--skip-web");
const SKIP_ANDROID = hasFlag("--skip-android");
const DEVICE = flag("--device", "");
const PORT = Number(flag("--port", "5189"));
const CDP_PORT = Number(flag("--cdp-port", "9229"));
const adbArgs = (...rest) => (DEVICE ? ["-s", DEVICE, ...rest] : rest);

// RMX5111: 1080x2372 @ 480dpi (3x), statusBars = 110px, navBars = 0px
const WIDTH = 1080;
const STATUS_BAR = 110;
const HEIGHT = 2372 - STATUS_BAR; // 2262
const DPR = 3;
const CSS_W = Math.round(WIDTH / DPR); // 360
const CSS_H = Math.round(HEIGHT / DPR); // 754

const OUT_DIR = path.join(ROOT, ".tmp", "parity", LANG === "ru" ? THEME : `${THEME}-${LANG}`);
fs.mkdirSync(OUT_DIR, { recursive: true });

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

function findChrome() {
  const localApp = process.env.LOCALAPPDATA || "";
  const candidates = [
    path.join(localApp, "ms-playwright", "chromium-1148", "chrome-win", "chrome.exe"),
    "C:\\Program Files (x86)\\Microsoft\\Edge\\Application\\msedge.exe",
    "C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe",
  ];
  for (const c of candidates) {
    if (fs.existsSync(c)) return c;
  }
  throw new Error("No Chromium/Edge binary found for web reference capture");
}

class CdpClient {
  constructor(ws) {
    this.ws = ws;
    this.id = 0;
    this.pending = new Map();
    ws.addEventListener("message", (ev) => {
      const msg = JSON.parse(ev.data.toString());
      if (msg.id && this.pending.has(msg.id)) {
        const { resolve, reject } = this.pending.get(msg.id);
        this.pending.delete(msg.id);
        if (msg.error) reject(new Error(msg.error.message));
        else resolve(msg.result);
      }
    });
  }
  send(method, params = {}) {
    const id = ++this.id;
    return new Promise((resolve, reject) => {
      this.pending.set(id, { resolve, reject });
      this.ws.send(JSON.stringify({ id, method, params }));
    });
  }
  async eval(expression) {
    const res = await this.send("Runtime.evaluate", {
      expression,
      awaitPromise: true,
      returnByValue: true,
    });
    if (res.exceptionDetails) {
      throw new Error(res.exceptionDetails.text || "JS eval error");
    }
    return res.result?.value;
  }
  async screenshot(filePath) {
    const { data } = await this.send("Page.captureScreenshot", { format: "png" });
    const raw = Buffer.from(data, "base64");
    await sharp(raw).resize(WIDTH, HEIGHT, { fit: "cover", position: "top" }).png().toFile(filePath);
  }
  close() {
    this.ws.close();
  }
}

async function waitForUrl(url, timeoutMs = 20_000) {
  const start = Date.now();
  while (Date.now() - start < timeoutMs) {
    try {
      const r = await fetch(url);
      if (r.ok) return;
    } catch {}
    await sleep(250);
  }
  throw new Error(`Timed out waiting for ${url}`);
}

async function captureWeb() {
  console.log(`[web] Starting Vite dev server on :${PORT}...`);
  const vite = spawn(
    process.platform === "win32" ? "cmd.exe" : "pnpm",
    process.platform === "win32"
      ? ["/c", "pnpm", "--filter", "@meshnet/web", "exec", "vite", "--port", String(PORT), "--strictPort"]
      : ["--filter", "@meshnet/web", "exec", "vite", "--port", String(PORT), "--strictPort"],
    { cwd: ROOT, stdio: "ignore" },
  );

  const chromeBin = findChrome();
  const userDataDir = path.join(ROOT, ".tmp", "parity-chrome-profile");
  fs.rmSync(userDataDir, { recursive: true, force: true });
  const chrome = spawn(
    chromeBin,
    [
      "--headless=new",
      `--remote-debugging-port=${CDP_PORT}`,
      `--user-data-dir=${userDataDir}`,
      IS_EN ? "--lang=en-US" : "--lang=ru-RU",
      "--disable-gpu-sandbox",
      "--no-first-run",
      "--no-default-browser-check",
      "about:blank",
    ],
    { stdio: "ignore" },
  );

  try {
    await waitForUrl(`http://127.0.0.1:${PORT}/`);
    await waitForUrl(`http://127.0.0.1:${CDP_PORT}/json/list`);
    const targets = await (await fetch(`http://127.0.0.1:${CDP_PORT}/json/list`)).json();
    const pageTarget = targets.find((t) => t.type === "page");
    const ws = new WebSocket(pageTarget.webSocketDebuggerUrl);
    await new Promise((res, rej) => {
      ws.addEventListener("open", res, { once: true });
      ws.addEventListener("error", rej, { once: true });
    });
    const cdp = new CdpClient(ws);
    await cdp.send("Page.enable");
    await cdp.send("Runtime.enable");
    await cdp.send("Emulation.setDeviceMetricsOverride", {
      width: CSS_W,
      height: CSS_H,
      deviceScaleFactor: DPR,
      mobile: true,
    });

    const waitForText = async (substr, timeoutMs = 15_000) => {
      const start = Date.now();
      while (Date.now() - start < timeoutMs) {
        const ok = await cdp.eval(`(document.body?.innerText || "").includes(${JSON.stringify(substr)})`);
        if (ok) return true;
        await sleep(200);
      }
      return false;
    };

    // Load page, set theme & language in localStorage, reload
    await cdp.send("Page.navigate", { url: `http://127.0.0.1:${PORT}/?demo` });
    await waitForText("Ommesh");
    await cdp.eval(`(() => {
      localStorage.setItem("meshnet.theme", ${JSON.stringify(THEME)});
      localStorage.setItem("meshnet.language", ${JSON.stringify(LANG)});
    })()`);
    await cdp.send("Page.reload", { ignoreCache: true });
    await sleep(600);
    const L = IS_EN
      ? {
          demo: "Demo",
          chats: "Chats",
          mesh: "Mesh",
          settings: "Settings",
          appearance: "Appearance",
          consoleRe: "Console",
          signIn: "Sign in",
          neighbours: "Neighbours",
          askRepeater: "Ask the repeater",
        }
      : {
          demo: "Демо",
          chats: "Чаты",
          mesh: "Сеть",
          settings: "Настройки",
          appearance: "Оформление",
          consoleRe: "Консоль",
          signIn: "Войти",
          neighbours: "Соседи",
          askRepeater: "Запросить у репитера",
        };
    await waitForText(L.demo, 12_000);
    await sleep(300);

    const clickText = async (selector, textSubstr) => {
      const ok = await cdp.eval(`(() => {
        const els = [...document.querySelectorAll(${JSON.stringify(selector)})];
        const hit = els.find(e => (e.textContent || "").includes(${JSON.stringify(textSubstr)}));
        if (!hit) return false;
        (hit.closest("button, a, [role=button]") || hit).click();
        return true;
      })()`);
      if (!ok) console.log(`[web] WARN: clickText(${selector}, ${textSubstr}) missed`);
      return ok;
    };

    if (SCREENS.includes("connect")) {
      await clickText("button", L.demo);
      await sleep(300);
      await cdp.screenshot(path.join(OUT_DIR, "ref_connect.png"));
      console.log("[web] Captured ref_connect.png");
    }

    // Enter Demo radio
    const needsConnected = SCREENS.some((s) => s !== "connect");
    if (needsConnected) {
      await clickText("button", L.demo);
      await sleep(400);
      await clickText("button", "MeshCore-demo");
      await waitForText(L.chats, 8000);
      await sleep(900);
    }

    const goTab = async (label) => {
      // Back out of any detail screen first
      for (let i = 0; i < 3; i++) {
        const backed = await cdp.eval(`(() => {
          const btn = document.querySelector(".screen-head button[aria-label], .head button.icon-btn");
          if (btn && (btn.getAttribute("aria-label") || "").match(/Назад|Back/i)) { btn.click(); return true; }
          return false;
        })()`);
        if (!backed) break;
        await sleep(250);
      }
      await clickText(".tabbar button, nav button", label);
      await sleep(500);
    };

    if (SCREENS.includes("chats")) {
      await goTab(L.chats);
      await cdp.screenshot(path.join(OUT_DIR, "ref_chats.png"));
      console.log("[web] Captured ref_chats.png");
    }

    if (SCREENS.includes("chat_public")) {
      await goTab(L.chats);
      await clickText("button", "Public");
      await sleep(600);
      await cdp.screenshot(path.join(OUT_DIR, "ref_chat_public.png"));
      console.log("[web] Captured ref_chat_public.png");
    }

    if (SCREENS.includes("chat_alice")) {
      await goTab(L.chats);
      await clickText("button", "Alice");
      await sleep(600);
      await cdp.screenshot(path.join(OUT_DIR, "ref_chat_alice.png"));
      console.log("[web] Captured ref_chat_alice.png");
    }

    if (SCREENS.includes("mesh")) {
      await goTab(L.mesh);
      await sleep(1200);
      await cdp.screenshot(path.join(OUT_DIR, "ref_mesh.png"));
      console.log("[web] Captured ref_mesh.png");
    }

    if (SCREENS.includes("settings")) {
      await goTab(L.settings);
      await sleep(500);
      await cdp.screenshot(path.join(OUT_DIR, "ref_settings.png"));
      console.log("[web] Captured ref_settings.png");
    }

    if (SCREENS.includes("settings_appearance")) {
      await goTab(L.settings);
      await sleep(300);
      await clickText("button, .line, .row", L.appearance);
      await sleep(500);
      await cdp.screenshot(path.join(OUT_DIR, "ref_settings_appearance.png"));
      console.log("[web] Captured ref_settings_appearance.png");
    }

    if (SCREENS.includes("console_radio")) {
      await goTab(L.settings);
      await sleep(300);
      await cdp.eval(`(() => {
        const btn = document.querySelector('header.list-head button[aria-label*="' + ${JSON.stringify(L.consoleRe)} + '"], header.list-head button[title*="' + ${JSON.stringify(L.consoleRe)} + '"]');
        if (btn) btn.click();
      })()`);
      await sleep(500);
      await cdp.screenshot(path.join(OUT_DIR, "ref_console_radio.png"));
      console.log("[web] Captured ref_console_radio.png");
    }

    if (SCREENS.includes("console_radio_filled")) {
      await goTab(L.settings);
      await sleep(300);
      await cdp.eval(`(() => {
        const btn = document.querySelector('header.list-head button[aria-label*="' + ${JSON.stringify(L.consoleRe)} + '"], header.list-head button[title*="' + ${JSON.stringify(L.consoleRe)} + '"]');
        if (btn) btn.click();
      })()`);
      await sleep(400);
      await cdp.eval(`(() => {
        const inp = document.querySelector('.console-compose input');
        if (!inp) return;
        const setter = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value').set;
        setter.call(inp, 'ver');
        inp.dispatchEvent(new Event('input', { bubbles: true }));
      })()`);
      await sleep(150);
      await cdp.eval(`(() => {
        const btn = document.querySelector('.console-compose button[type="submit"]');
        if (btn) btn.click();
      })()`);
      await sleep(600);
      await cdp.screenshot(path.join(OUT_DIR, "ref_console_radio_filled.png"));
      console.log("[web] Captured ref_console_radio_filled.png");
    }

    if (SCREENS.includes("repeater_sheet") || SCREENS.includes("repeater_signed_in") || SCREENS.includes("repeater_neighbours")) {
      await goTab(L.mesh);
      await sleep(900);
      await clickText("button, .row", "Hill Repeater");
      await sleep(700);
      if (SCREENS.includes("repeater_sheet")) {
        await cdp.screenshot(path.join(OUT_DIR, "ref_repeater_sheet.png"));
        console.log("[web] Captured ref_repeater_sheet.png");
      }
      if (SCREENS.includes("repeater_signed_in") || SCREENS.includes("repeater_neighbours")) {
        // Sign in with blank password (demo grants admin)
        await clickText(".hero-actions button", L.signIn);
        await sleep(400);
        await cdp.eval(`(() => {
          const btn = document.querySelector('dialog[open] button[type="submit"]');
          if (btn) btn.click();
        })()`);
        await sleep(2200);
        if (SCREENS.includes("repeater_signed_in")) {
          // Request telemetry and status
          await cdp.eval(`(() => {
            const btns = [...document.querySelectorAll('.profile-sheet button.line-action')];
            if (btns[0]) btns[0].click();
          })()`);
          await sleep(1900);
          await cdp.eval(`(() => {
            const btns = [...document.querySelectorAll('.profile-sheet button.line-action')];
            if (btns[1]) btns[1].click();
          })()`);
          await sleep(1900);
          // Expand pull-sheet to full height so readings, stats, clock, manage, details are visible
          await cdp.eval(`(() => {
            const grab = document.querySelector('.pull-sheet .pull-grab');
            if (grab) grab.click();
          })()`);
          await sleep(500);
          await cdp.screenshot(path.join(OUT_DIR, "ref_repeater_signed_in.png"));
          console.log("[web] Captured ref_repeater_signed_in.png");
        }
        if (SCREENS.includes("repeater_neighbours")) {
          await clickText(".profile-sheet button.line", L.neighbours);
          await sleep(500);
          await clickText("button", L.askRepeater);
          await sleep(2200);
          await cdp.screenshot(path.join(OUT_DIR, "ref_repeater_neighbours.png"));
          console.log("[web] Captured ref_repeater_neighbours.png");
        }
      }
    }

    cdp.close();
  } finally {
    chrome.kill();
    if (process.platform === "win32") {
      try { execFileSync("taskkill", ["/PID", String(vite.pid), "/T", "/F"], { stdio: "ignore" }); } catch {}
    } else {
      vite.kill();
    }
  }
}

async function captureAndroid() {
  console.log("[android] Waking screen & capturing screens on connected ADB device...");
  try {
    execFileSync("adb", adbArgs("shell", "input", "keyevent", "KEYCODE_WAKEUP"), { stdio: "ignore" });
    execFileSync("adb", adbArgs("shell", "wm", "dismiss-keyguard"), { stdio: "ignore" });
    execFileSync("adb", adbArgs("shell", "am", "force-stop", "dev.cm4ker.meshnet"), { stdio: "ignore" });
  } catch {}
  await sleep(600);
  // Warm up Demo connection from a clean process so the first captured screen is already READY
  execFileSync("adb", adbArgs(
    "shell", "am", "start",
    "-n", "dev.cm4ker.meshnet/dev.cm4ker.meshnet.app.MainActivity",
    "--es", "parity_screen", "mesh",
    "--es", "parity_theme", THEME,
    "--es", "parity_lang", LANG,
  ), { stdio: "ignore" });
  await sleep(4800);
  for (const screen of SCREENS) {
    const startArgs = [
      "shell", "am", "start",
      "-n", "dev.cm4ker.meshnet/dev.cm4ker.meshnet.app.MainActivity",
      "--es", "parity_screen", screen === "console_radio_filled" ? "console_radio" : screen,
      "--es", "parity_theme", THEME,
      "--es", "parity_lang", LANG,
    ];
    if (screen === "console_radio_filled") {
      startArgs.push("--es", "console_cmd", "ver");
    }
    execFileSync("adb", adbArgs(...startArgs), { stdio: "ignore" });
    const waitMs =
      screen === "mesh" ? 2600 :
      screen === "repeater_signed_in" ? 3000 :
      screen === "repeater_neighbours" ? 2600 :
      screen === "repeater_sheet" ? 2000 :
      1400;
    await sleep(waitMs);
    const raw = execFileSync("adb", adbArgs("exec-out", "screencap", "-p"), { maxBuffer: 20 * 1024 * 1024 });
    const outPath = path.join(OUT_DIR, `nat_${screen}.png`);
    await sharp(raw)
      .extract({ left: 0, top: STATUS_BAR, width: WIDTH, height: HEIGHT })
      .png()
      .toFile(outPath);
    console.log(`[android] Captured nat_${screen}.png`);
  }
}

async function compareScreen(screen) {
  const refPath = path.join(OUT_DIR, `ref_${screen}.png`);
  const natPath = path.join(OUT_DIR, `nat_${screen}.png`);
  if (!fs.existsSync(refPath) || !fs.existsSync(natPath)) return null;

  const refPng = PNG.sync.read(fs.readFileSync(refPath));
  const natPng = PNG.sync.read(fs.readFileSync(natPath));
  const w = Math.min(refPng.width, natPng.width);
  const h = Math.min(refPng.height, natPng.height);
  const diffPng = new PNG({ width: w, height: h });

  const headerEnd = 160;
  const bottomStart = h - 180;
  let totalDiff = 0;
  let headerDiff = 0;
  let bodyDiff = 0;
  let bottomDiff = 0;
  let headerPx = 0;
  let bodyPx = 0;
  let bottomPx = 0;

  for (let y = 0; y < h; y++) {
    for (let x = 0; x < w; x++) {
      const i = (y * w + x) * 4;
      const dr = Math.abs(refPng.data[i] - natPng.data[i]);
      const dg = Math.abs(refPng.data[i + 1] - natPng.data[i + 1]);
      const db = Math.abs(refPng.data[i + 2] - natPng.data[i + 2]);
      const delta = Math.max(dr, dg, db);
      const isDiff = delta > 14;
      if (y < headerEnd) {
        headerPx++;
        if (isDiff) headerDiff++;
      } else if (y >= bottomStart) {
        bottomPx++;
        if (isDiff) bottomDiff++;
      } else {
        bodyPx++;
        if (isDiff) bodyDiff++;
      }
      if (isDiff) {
        totalDiff++;
        diffPng.data[i] = 255;
        diffPng.data[i + 1] = Math.max(0, 180 - delta);
        diffPng.data[i + 2] = 60;
        diffPng.data[i + 3] = 255;
      } else {
        // Dimmed grayscale background so layout context stays visible
        const lum = Math.round((refPng.data[i] + refPng.data[i + 1] + refPng.data[i + 2]) / 9);
        diffPng.data[i] = lum;
        diffPng.data[i + 1] = lum;
        diffPng.data[i + 2] = lum;
        diffPng.data[i + 3] = 255;
      }
    }
  }

  const diffBuf = PNG.sync.write(diffPng);
  const gap = 24;
  const scale = 0.5; // 540x1131 per panel -> crisp 1668x1131 collage
  const pw = Math.round(w * scale);
  const ph = Math.round(h * scale);

  const [refSmall, natSmall, diffSmall] = await Promise.all([
    sharp(refPath).resize(pw, ph).toBuffer(),
    sharp(natPath).resize(pw, ph).toBuffer(),
    sharp(diffBuf).resize(pw, ph).toBuffer(),
  ]);

  const collagePath = path.join(OUT_DIR, `collage_${screen}.png`);
  await sharp({
    create: { width: pw * 3 + gap * 2, height: ph, channels: 4, background: { r: 16, g: 16, b: 20, alpha: 1 } },
  })
    .composite([
      { input: refSmall, left: 0, top: 0 },
      { input: natSmall, left: pw + gap, top: 0 },
      { input: diffSmall, left: (pw + gap) * 2, top: 0 },
    ])
    .png()
    .toFile(collagePath);

  const pct = (n, d) => Number(((n / Math.max(1, d)) * 100).toFixed(2));
  return {
    screen,
    overallPct: pct(totalDiff, w * h),
    headerPct: pct(headerDiff, headerPx),
    bodyPct: pct(bodyDiff, bodyPx),
    bottomPct: pct(bottomDiff, bottomPx),
    collage: collagePath,
  };
}

async function main() {
  if (!SKIP_WEB) await captureWeb();
  if (!SKIP_ANDROID) await captureAndroid();

  const results = [];
  for (const screen of SCREENS) {
    const r = await compareScreen(screen);
    if (r) results.push(r);
  }
  results.sort((a, b) => b.overallPct - a.overallPct);
  const reportPath = path.join(OUT_DIR, "report.json");
  fs.writeFileSync(reportPath, JSON.stringify({ theme: THEME, results }, null, 2));

  console.log("\n=== Visual Parity Report (" + THEME + ") ===");
  console.log("Screen                | Overall | Header |  Body  | Bottom");
  console.log("----------------------+---------+--------+--------+-------");
  for (const r of results) {
    console.log(
      `${r.screen.padEnd(21)} | ${String(r.overallPct + "%").padStart(7)} | ${String(r.headerPct + "%").padStart(6)} | ${String(r.bodyPct + "%").padStart(6)} | ${String(r.bottomPct + "%").padStart(6)}`,
    );
  }
  console.log(`\nReport & collages saved to: ${OUT_DIR}`);
}

main().catch((err) => {
  console.error(err);
  process.exit(1);
});
