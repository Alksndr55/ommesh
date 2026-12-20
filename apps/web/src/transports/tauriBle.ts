/**
 * BLE through the desktop shell's plugin (`tauri-plugin-blec`, btleplug
 * underneath): the shell scans and lists, the client picks. One connection at
 * a time is what the plugin offers. Keep a second slot from replacing the first.
 */

import { BaseTransport, BLE } from "@meshnet/meshcore";
import type { Connector, FoundDevice } from "./types.js";
import { t } from "../i18n/index.js";

type Blec = typeof import("@mnlphlp/plugin-blec");

let plugin: Promise<Blec> | null = null;
function blec(): Promise<Blec> {
  plugin ??= import("@mnlphlp/plugin-blec");
  return plugin;
}

let owner: TauriBleTransport | null = null;

class TauriBleTransport extends BaseTransport {
  private closing: Promise<void> | null = null;
  readonly kind = "ble" as const;

  constructor(
    private readonly api: Blec,
    readonly label: string,
  ) {
    super();
  }

  async send(frame: Uint8Array): Promise<void> {
    if (this.isClosed || owner !== this || this.closing) throw new Error("Bluetooth device disconnected");
    // With response, on purpose. The firmware's UART characteristics demand an
    // encrypted, MITM-protected link (the PIN pairing); an unacknowledged
    // write to one over a link that is not yet encrypted is dropped by the
    // stack without a word, whereas an acknowledged write either makes
    // Windows raise the link to the bond's encryption or fails out loud.
    try {
      await this.api.send(BLE.rx, Array.from(frame), "withResponse", BLE.service);
    } catch (error) {
      throw new Error(explainBleError(error));
    }
  }

  receive(data: number[]): void {
    if (data.length === 0) return;
    this.emitFrame(Uint8Array.from(data));
  }

  onDropped(): void {
    if (owner !== this || this.closing) return;
    this.emitClose(new Error("Bluetooth device disconnected"));
    void this.shutdown();
  }

  protected shutdown(): Promise<void> {
    return this.closing ??= Promise.resolve().then(() => this.release());
  }

  private async release(): Promise<void> {
    if (owner !== this) return;
    try {
      await this.api.unsubscribe(BLE.tx, BLE.service);
    } catch {
      // Already gone.
    }
    try {
      await this.api.disconnect();
    } catch {
      // Already gone.
    } finally {
      if (owner === this) owner = null;
    }
  }
}

/** The words the stack uses when the bond is missing or stale, turned into what to do about it. */
function explainBleError(error: unknown): string {
  const text = error instanceof Error ? error.message : String(error);
  if (/auth|encrypt|pair|bond|access.?denied|insufficient/i.test(text)) {
    return t("connect.error.bleWantsPairing", { error: text });
  }
  return text;
}

function looksLikeRadio(device: import("@mnlphlp/plugin-blec").BleDevice): boolean {
  return (
    device.services.some((s) => s.toLowerCase() === BLE.service) ||
    (device.name?.startsWith(BLE.namePrefix) ?? false)
  );
}

function found(device: import("@mnlphlp/plugin-blec").BleDevice): FoundDevice {
  return {
    id: device.address,
    name: device.name || "MeshCore",
    detail: device.address,
    rssi: device.rssi || null,
  };
}

const SCAN_MS = 10_000;

export const tauriBleConnector: Connector = {
  id: "tauri-ble",
  kind: "ble",
  get title() {
    return t("connect.transport.bluetooth");
  },
  get description() {
    return t("connect.describe.shellBle");
  },
  mode: "scan",

  async scan(onFound, signal) {
    const api = await blec();
    if (!(await api.checkPermissions(true))) throw new Error(t("connect.error.blePermission"));
    const seen = new Map<string, FoundDevice>();
    const stop = () => api.stopScan().catch(() => undefined);
    signal.addEventListener("abort", stop, { once: true });
    await api.startScan((devices) => {
      for (const d of devices) if (looksLikeRadio(d)) seen.set(d.address, found(d));
      onFound([...seen.values()]);
    }, SCAN_MS);
  },

  async remembered() {
    return [];
  },

  async connect(device, options) {
    if (!device) throw new Error(t("connect.error.pickRadio"));
    return openPluginRadio(await blec(), device, options?.signal);
  },
};

/** The blec plugin takes no link id on writes. Reserve it before the scan
 * and keep it through unsubscribe/disconnect, including a failed open. */
export async function openPluginRadio(api: Blec, device: FoundDevice, signal?: AbortSignal): Promise<BaseTransport> {
  if (owner) throw new Error(t("connect.error.onePluginRadio"));
  const transport = new TauriBleTransport(api, device.name);
  owner = transport;
  let opening = true;
  let dropped = false;
  try {
    await ensureSeen(api, device.id);
    signal?.throwIfAborted();
    await api.connect(device.id, () => {
      if (opening) dropped = true;
      else transport.onDropped();
    });
    if (dropped) throw new Error("Bluetooth device disconnected");
    signal?.throwIfAborted();
    await api.subscribe(BLE.tx, BLE.service, (data) => transport.receive(data));
    if (dropped) throw new Error("Bluetooth device disconnected");
    signal?.throwIfAborted();
    opening = false;
    return transport;
  } catch (error) {
    await transport.close();
    throw error;
  }
}

async function ensureSeen(api: Blec, address: string): Promise<void> {
  await new Promise<void>((resolve) => {
    let done = false;
    const finish = () => {
      if (done) return;
      done = true;
      api.stopScan().catch(() => undefined);
      resolve();
    };
    api
      .startScan((devices) => {
        if (devices.some((d) => d.address === address)) finish();
      }, 6000)
      .then(finish, finish);
  });
}
