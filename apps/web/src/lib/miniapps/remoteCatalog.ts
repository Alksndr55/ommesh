/**
 * Remote mini-app catalog client (`catalog.json` + `.omapp` packages).
 *
 * Merges the offline built-in `STORE_CATALOG` with the official hosted catalog
 * (GitHub Pages for `cm4ker/ommesh-miniapps`), verifies every downloaded
 * `.omapp` against its declared SHA-256 digest before decoding, and caches the
 * latest manifest locally so the Store stays usable offline.
 */

import * as wasm from "@meshnet/meshcore-wasm";
import { useSyncExternalStore } from "react";
import {
  decodeOmapp,
  MAX_OMAPP_BYTES,
  type LocalizedText,
  type MiniAppPackage,
  type MiniAppPermission,
  type MiniAppScope,
} from "@ommesh/miniapp-sdk";
import { readSetting, writeSetting } from "../storage.js";
import { compareVersions } from "../version.js";
import { STORE_CATALOG, type CatalogEntry } from "./catalog.js";
import { installAndReplay } from "./runtime.js";
import type { InstalledMiniApp } from "./store.js";

export const DEFAULT_CATALOG_BASE_URL = "https://cm4ker.github.io/ommesh-miniapps";
export const FALLBACK_CATALOG_BASE_URL = "https://raw.githubusercontent.com/cm4ker/ommesh-miniapps/gh-pages";
const CACHE_KEY = "meshnet.miniapps.remoteCatalog";
const REFRESH_COOLDOWN_MS = 5 * 60_000;
const FETCH_TIMEOUT_MS = 12_000;

export interface RemoteCatalogItem {
  id: string;
  appId: number;
  version: string;
  name: LocalizedText;
  description?: LocalizedText;
  author: string;
  scope: MiniAppScope;
  minProtocol?: number;
  permissions: MiniAppPermission[];
  verified: boolean;
  sizeBytes: number;
  sha256: string;
  iconSvg?: string;
  file: string;
}

export interface RemoteCatalogDocument {
  schema: 1;
  updatedAt: string;
  apps: RemoteCatalogItem[];
}

export interface StoreCatalogItem {
  id: string;
  appId: number;
  version: string;
  name: LocalizedText;
  description?: LocalizedText;
  author: string;
  scope: MiniAppScope;
  minProtocol?: number;
  permissions: MiniAppPermission[];
  verified: boolean;
  sizeBytes: number;
  iconSvg: string;
  /** Where installation pulls the package bytes from. */
  origin: "builtin" | "remote";
  builtinPkg?: MiniAppPackage;
  remoteFile?: string;
  remoteBaseUrl?: string;
  sha256?: string;
}

export interface RemoteCatalogState {
  items: StoreCatalogItem[];
  loading: boolean;
  error: string | null;
  checkedAt: number;
  updatedAt: string | null;
  /** True once a live fetch succeeded in this session (or cache is present). */
  hasRemote: boolean;
}

const FALLBACK_ICON_SVG =
  `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><rect x="4" y="4" width="16" height="16" rx="3"/><path d="M9 9h6v6H9z"/></svg>`;

/** Computes lowercase hex SHA-256 of `bytes` via Rust `meshcore-domain::omapp` (WASM). */
export async function sha256Hex(bytes: Uint8Array): Promise<string> {
  return wasm.sha256Hex(bytes);
}

/** Validates and sanitizes an untrusted `catalog.json` payload via Rust `meshcore-domain::omapp` (WASM). */
export function parseRemoteCatalog(raw: unknown): RemoteCatalogDocument | null {
  if (!raw || typeof raw !== "object") return null;
  return (wasm.parseRemoteCatalogJson(JSON.stringify(raw)) as RemoteCatalogDocument | null) ?? null;
}

/** Merges offline built-in catalog entries with the latest remote catalog manifest. */
export function mergeCatalogs(
  builtin: CatalogEntry[],
  remote: RemoteCatalogDocument | null,
  remoteBaseUrl?: string,
): StoreCatalogItem[] {
  const byId = new Map<string, StoreCatalogItem>();

  for (const entry of builtin) {
    const m = entry.pkg.manifest;
    byId.set(m.id, {
      id: m.id,
      appId: m.appId,
      version: m.version,
      name: m.name,
      ...(m.description !== undefined ? { description: m.description } : {}),
      author: m.author,
      scope: m.scope,
      ...(m.minProtocol !== undefined ? { minProtocol: m.minProtocol } : {}),
      permissions: m.permissions,
      verified: entry.verified,
      sizeBytes: entry.sizeBytes,
      iconSvg: entry.pkg.iconSvg,
      origin: "builtin",
      builtinPkg: entry.pkg,
    });
  }

  if (remote) {
    for (const r of remote.apps) {
      const existing = byId.get(r.id);
      if (existing && compareVersions(r.version, existing.version) <= 0) {
        // Built-in bundle is already up-to-date or newer — keep instant offline install.
        continue;
      }
      byId.set(r.id, {
        id: r.id,
        appId: r.appId,
        version: r.version,
        name: r.name,
        ...(r.description !== undefined ? { description: r.description } : {}),
        author: r.author,
        scope: r.scope,
        ...(r.minProtocol !== undefined ? { minProtocol: r.minProtocol } : {}),
        permissions: r.permissions,
        verified: r.verified,
        sizeBytes: r.sizeBytes,
        iconSvg: r.iconSvg ?? existing?.iconSvg ?? FALLBACK_ICON_SVG,
        origin: "remote",
        ...(existing?.builtinPkg ? { builtinPkg: existing.builtinPkg } : {}),
        remoteFile: r.file,
        ...(remoteBaseUrl ? { remoteBaseUrl } : {}),
        sha256: r.sha256,
      });
    }
  }

  return Array.from(byId.values());
}

/** Returns true when `item` offers a newer version than `installed`. */
export function hasCatalogUpdate(installed: InstalledMiniApp | undefined, item: StoreCatalogItem): boolean {
  if (!installed) return false;
  return compareVersions(item.version, installed.pkg.manifest.version) > 0;
}

/** Counts how many installed mini-apps currently have a newer version in `items`. */
export function countCatalogUpdates(installed: Record<string, InstalledMiniApp>, items: StoreCatalogItem[]): number {
  let n = 0;
  for (const item of items) {
    if (hasCatalogUpdate(installed[item.id], item)) n++;
  }
  return n;
}

/** Downloads and SHA-256-verifies a `.omapp` bundle for a catalog entry. */
export async function fetchCatalogPackage(
  item: StoreCatalogItem,
  options: { baseUrl?: string; fetcher?: typeof fetch } = {},
): Promise<MiniAppPackage> {
  if (item.origin === "builtin" && item.builtinPkg) {
    return item.builtinPkg;
  }
  if (!item.remoteFile || !item.sha256 || !wasm.isValidOmappFilename(item.remoteFile)) {
    if (item.builtinPkg) return item.builtinPkg;
    throw new Error("invalid remote catalog entry");
  }
  const baseUrls = options.baseUrl
    ? [options.baseUrl.replace(/\/+$/, "")]
    : Array.from(
        new Set(
          [item.remoteBaseUrl, DEFAULT_CATALOG_BASE_URL, FALLBACK_CATALOG_BASE_URL]
            .filter((u): u is string => Boolean(u))
            .map((u) => u.replace(/\/+$/, "")),
        ),
      );
  const fetcher = options.fetcher ?? fetch;
  let bytes: Uint8Array | null = null;
  let lastError: unknown = null;
  for (const baseUrl of baseUrls) {
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), FETCH_TIMEOUT_MS);
    try {
      const res = await fetcher(`${baseUrl}/${encodeURIComponent(item.remoteFile)}`, {
        cache: "no-cache",
        signal: controller.signal,
      });
      if (!res.ok) throw new Error(`HTTP ${res.status}`);
      const buf = await res.arrayBuffer();
      if (buf.byteLength === 0 || buf.byteLength > MAX_OMAPP_BYTES) {
        throw new Error(`unexpected package size (${buf.byteLength} B)`);
      }
      bytes = new Uint8Array(buf);
      break;
    } catch (err) {
      lastError = err;
    } finally {
      clearTimeout(timer);
    }
  }
  if (!bytes) {
    throw lastError instanceof Error ? lastError : new Error("could not download package");
  }

  const actualHash = await sha256Hex(bytes);
  if (actualHash !== item.sha256.toLowerCase()) {
    throw new Error("package integrity check failed (SHA-256 mismatch)");
  }

  const pkg = decodeOmapp(bytes);
  if (pkg.manifest.id !== item.id || pkg.manifest.appId !== item.appId) {
    throw new Error("package manifest does not match catalog entry");
  }
  return pkg;
}

// ---- Reactive store state ----

function loadCachedRemote(): RemoteCatalogDocument | null {
  const raw = readSetting<unknown>(CACHE_KEY, null);
  return parseRemoteCatalog(raw);
}

let cachedRemote: RemoteCatalogDocument | null = loadCachedRemote();
let state: RemoteCatalogState = {
  items: mergeCatalogs(STORE_CATALOG, cachedRemote),
  loading: false,
  error: null,
  checkedAt: 0,
  updatedAt: cachedRemote?.updatedAt ?? null,
  hasRemote: cachedRemote !== null,
};

const listeners = new Set<() => void>();
let inFlight: Promise<boolean> | null = null;

function setState(patch: Partial<RemoteCatalogState>): void {
  state = { ...state, ...patch };
  for (const fn of listeners) fn();
}

export function getStoreCatalogState(): RemoteCatalogState {
  return state;
}

export function subscribeStoreCatalog(listener: () => void): () => void {
  listeners.add(listener);
  return () => listeners.delete(listener);
}

export function useStoreCatalog(): RemoteCatalogState {
  return useSyncExternalStore(subscribeStoreCatalog, getStoreCatalogState);
}

export function findMergedCatalogById(id: string): StoreCatalogItem | null {
  return state.items.find((i) => i.id === id) ?? null;
}

export function findMergedCatalogByAppId(appId: number): StoreCatalogItem | null {
  if (appId === 0) return null;
  return state.items.find((i) => i.appId === appId) ?? null;
}

/**
 * Refreshes the remote catalog manifest from `baseUrl/catalog.json`.
 * Quietly keeps the built-in + cached catalog when offline.
 */
export function refreshRemoteCatalog(
  options: { force?: boolean; baseUrl?: string; fetcher?: typeof fetch } = {},
): Promise<boolean> {
  if (!options.force && state.checkedAt > 0 && Date.now() - state.checkedAt < REFRESH_COOLDOWN_MS) {
    return Promise.resolve(state.hasRemote);
  }
  if (inFlight) return inFlight;

  const baseUrls = options.baseUrl
    ? [options.baseUrl.replace(/\/+$/, "")]
    : [DEFAULT_CATALOG_BASE_URL, FALLBACK_CATALOG_BASE_URL];
  const fetcher = options.fetcher ?? fetch;
  setState({ loading: true, error: null });

  inFlight = (async () => {
    let lastError: unknown = null;
    try {
      for (const baseUrl of baseUrls) {
        const controller = new AbortController();
        const timer = setTimeout(() => controller.abort(), FETCH_TIMEOUT_MS);
        try {
          const res = await fetcher(`${baseUrl}/catalog.json`, {
            cache: "no-cache",
            signal: controller.signal,
          });
          if (!res.ok) throw new Error(`HTTP ${res.status}`);
          const json: unknown = await res.json();
          const parsed = parseRemoteCatalog(json);
          if (!parsed) throw new Error("invalid catalog.json schema");
          cachedRemote = parsed;
          writeSetting(CACHE_KEY, parsed);
          setState({
            items: mergeCatalogs(STORE_CATALOG, parsed, baseUrl),
            loading: false,
            error: null,
            checkedAt: Date.now(),
            updatedAt: parsed.updatedAt || null,
            hasRemote: true,
          });
          return true;
        } catch (err) {
          lastError = err;
        } finally {
          clearTimeout(timer);
        }
      }
      setState({
        loading: false,
        error: lastError instanceof Error ? lastError.message : String(lastError),
        checkedAt: Date.now(),
      });
      return false;
    } finally {
      inFlight = null;
    }
  })();

  return inFlight;
}

/** Downloads (if remote), verifies SHA-256, installs, and replays any pending LoRa packets. */
export async function installFromCatalog(
  item: StoreCatalogItem,
  options: { baseUrl?: string; fetcher?: typeof fetch } = {},
): Promise<MiniAppPackage> {
  const pkg = await fetchCatalogPackage(item, options);
  await installAndReplay(pkg, "catalog");
  return pkg;
}
