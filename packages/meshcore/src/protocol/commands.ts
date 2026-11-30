/**
 * Builders for every command the companion firmware handles — backed by Rust
 * `meshcore-protocol::commands` via WASM.
 */

import * as wasm from "@meshnet/meshcore-wasm";
import { unixNow } from "./bytes.js";
import { APP_PROTOCOL_VERSION, PUB_KEY_PREFIX_SIZE, TxtType } from "./codes.js";

export function assertTextFits(text: string, reserve = 0): Uint8Array {
  return wasm.cmdAssertTextFits(text, reserve);
}

export function deviceQuery(appVersion = APP_PROTOCOL_VERSION): Uint8Array {
  return wasm.cmdDeviceQuery(appVersion & 0xff);
}

export function appStart(appName: string): Uint8Array {
  return wasm.cmdAppStart(appName);
}

export function sendTextMessage(
  recipientPrefix: Uint8Array,
  text: string,
  options: { txtType?: number; attempt?: number; timestamp?: number } = {},
): Uint8Array {
  return wasm.cmdSendTextMessage(
    recipientPrefix,
    text,
    (options.txtType ?? TxtType.Plain) & 0xff,
    (options.attempt ?? 0) & 0xff,
    (options.timestamp ?? unixNow()) >>> 0,
  );
}

export function sendChannelTextMessage(
  channelIndex: number,
  text: string,
  options: { timestamp?: number; senderName?: string } = {},
): Uint8Array {
  return wasm.cmdSendChannelTextMessage(
    channelIndex & 0xff,
    text,
    (options.timestamp ?? unixNow()) >>> 0,
    options.senderName,
  );
}

export function getContacts(since?: number): Uint8Array {
  return wasm.cmdGetContacts(since === undefined ? undefined : since >>> 0);
}

export function getDeviceTime(): Uint8Array {
  return wasm.cmdGetDeviceTime();
}

export function setDeviceTime(unixSeconds = unixNow()): Uint8Array {
  return wasm.cmdSetDeviceTime(unixSeconds >>> 0);
}

export function sendSelfAdvert(flood = false): Uint8Array {
  return wasm.cmdSendSelfAdvert(flood);
}

export function setAdvertName(name: string): Uint8Array {
  return wasm.cmdSetAdvertName(name);
}

export function setAdvertLatLon(lat: number, lon: number): Uint8Array {
  return wasm.cmdSetAdvertLatLon(lat, lon);
}

export interface ContactRecordInput {
  publicKey: Uint8Array;
  type: number;
  flags: number;
  outPathLen: number;
  outPath: Uint8Array;
  name: string;
  lastAdvert: number;
  lat: number;
  lon: number;
  lastMod?: number;
}

export function addUpdateContact(c: ContactRecordInput): Uint8Array {
  return wasm.cmdAddUpdateContact({
    publicKey: Array.from(c.publicKey),
    type: c.type & 0xff,
    flags: c.flags & 0xff,
    outPathLen: c.outPathLen & 0xff,
    outPath: Array.from(c.outPath),
    name: c.name,
    lastAdvert: c.lastAdvert >>> 0,
    lat: c.lat,
    lon: c.lon,
    lastMod: c.lastMod === undefined ? null : c.lastMod >>> 0,
  });
}

export function removeContact(publicKey: Uint8Array): Uint8Array {
  return wasm.cmdRemoveContact(publicKey);
}

export function resetPath(publicKey: Uint8Array): Uint8Array {
  return wasm.cmdResetPath(publicKey);
}

export function shareContact(publicKey: Uint8Array): Uint8Array {
  return wasm.cmdShareContact(publicKey);
}

export function getContactByKey(publicKey: Uint8Array): Uint8Array {
  return wasm.cmdGetContactByKey(publicKey);
}

export function exportContact(publicKey?: Uint8Array): Uint8Array {
  return wasm.cmdExportContact(publicKey);
}

export function importContact(advert: Uint8Array): Uint8Array {
  return wasm.cmdImportContact(advert);
}

export function syncNextMessage(): Uint8Array {
  return wasm.cmdSyncNextMessage();
}

export interface RadioParams {
  frequencyKhz: number;
  bandwidthHz: number;
  spreadingFactor: number;
  codingRate: number;
  repeat?: boolean;
}

export function setRadioParams(p: RadioParams): Uint8Array {
  return wasm.cmdSetRadioParams({
    frequencyKhz: p.frequencyKhz,
    bandwidthHz: p.bandwidthHz,
    spreadingFactor: p.spreadingFactor & 0xff,
    codingRate: p.codingRate & 0xff,
    repeat: p.repeat ?? null,
  });
}

export function setRadioTxPower(dbm: number): Uint8Array {
  return wasm.cmdSetRadioTxPower(dbm);
}

export function getTuningParams(): Uint8Array {
  return wasm.cmdGetTuningParams();
}

export function setTuningParams(rxDelayBase: number, airtimeFactor: number): Uint8Array {
  return wasm.cmdSetTuningParams(rxDelayBase, airtimeFactor);
}

export interface OtherParams {
  manualAddContacts: number;
  telemetryModeBase: number;
  telemetryModeLocation: number;
  telemetryModeEnvironment: number;
  advertLocPolicy: number;
  multiAcks: number;
}

export function setOtherParams(p: OtherParams): Uint8Array {
  return wasm.cmdSetOtherParams(p);
}

export function setPathHashMode(mode: number): Uint8Array {
  return wasm.cmdSetPathHashMode(mode & 0xff);
}

export function reboot(): Uint8Array {
  return wasm.cmdReboot();
}

export function factoryReset(): Uint8Array {
  return wasm.cmdFactoryReset();
}

export function getBattAndStorage(): Uint8Array {
  return wasm.cmdGetBattAndStorage();
}

export function getChannel(index: number): Uint8Array {
  return wasm.cmdGetChannel(index & 0xff);
}

export function setChannel(index: number, name: string, secret: Uint8Array): Uint8Array {
  return wasm.cmdSetChannel(index & 0xff, name, secret);
}

export function sendLogin(publicKey: Uint8Array, password: string): Uint8Array {
  return wasm.cmdSendLogin(publicKey, password);
}

export function sendCliCommand(recipientPrefix: Uint8Array, text: string, timestamp?: number): Uint8Array {
  return wasm.cmdSendCliCommand(recipientPrefix, text, (timestamp ?? unixNow()) >>> 0);
}

function random4(): Uint8Array {
  const out = new Uint8Array(4);
  globalThis.crypto.getRandomValues(out);
  return out;
}

export function neighboursRequest(
  options: { count?: number; offset?: number; order?: number; prefixLength?: number; random?: Uint8Array } = {},
): Uint8Array {
  return wasm.cmdNeighboursRequest(
    (options.count ?? 10) & 0xff,
    (options.offset ?? 0) & 0xffff,
    (options.order ?? 0) & 0xff,
    (options.prefixLength ?? PUB_KEY_PREFIX_SIZE) & 0xff,
    options.random ?? random4(),
  );
}

export function accessListRequest(): Uint8Array {
  return wasm.cmdAccessListRequest();
}

export function ownerInfoRequest(): Uint8Array {
  return wasm.cmdOwnerInfoRequest();
}

export function mcrsNodeRequest(sub: number, payload?: Uint8Array): Uint8Array {
  return wasm.cmdMcrsNodeRequest(sub & 0xff, payload);
}

export function mcrsNodeInfoRequest(): Uint8Array {
  return wasm.cmdMcrsNodeInfoRequest();
}

export function avgMinMaxRequest(startSecsAgo: number, endSecsAgo = 0): Uint8Array {
  return wasm.cmdAvgMinMaxRequest(startSecsAgo >>> 0, endSecsAgo >>> 0);
}

export function logout(publicKey: Uint8Array): Uint8Array {
  return wasm.cmdLogout(publicKey);
}

export function hasConnection(publicKey: Uint8Array): Uint8Array {
  return wasm.cmdHasConnection(publicKey);
}

export function sendStatusReq(publicKey: Uint8Array): Uint8Array {
  return wasm.cmdSendStatusReq(publicKey);
}

export function sendTelemetryReq(publicKey?: Uint8Array): Uint8Array {
  return wasm.cmdSendTelemetryReq(publicKey);
}

export function sendBinaryReq(publicKey: Uint8Array, request: Uint8Array): Uint8Array {
  return wasm.cmdSendBinaryReq(publicKey, request);
}

export function sendAnonReq(publicKey: Uint8Array, request: Uint8Array): Uint8Array {
  return wasm.cmdSendAnonReq(publicKey, request);
}

export function sendTracePath(tag: number, auth: number, flags: number, path: Uint8Array): Uint8Array {
  return wasm.cmdSendTracePath(tag >>> 0, auth >>> 0, flags & 0xff, path);
}

export function sendPathDiscoveryReq(publicKey: Uint8Array): Uint8Array {
  return wasm.cmdSendPathDiscoveryReq(publicKey);
}

export function getStats(type: number): Uint8Array {
  return wasm.cmdGetStats(type & 0xff);
}

export function sendControlData(payload: Uint8Array): Uint8Array {
  return wasm.cmdSendControlData(payload);
}

export function nodeDiscoverRequest(tag: number, filter: number, options: { prefixOnly?: boolean; since?: number } = {}): Uint8Array {
  return wasm.cmdNodeDiscoverRequest(tag >>> 0, filter & 0xff, Boolean(options.prefixOnly), (options.since ?? 0) >>> 0);
}

export function getAdvertPath(publicKey: Uint8Array): Uint8Array {
  return wasm.cmdGetAdvertPath(publicKey);
}

export function setDevicePin(pin: number): Uint8Array {
  return wasm.cmdSetDevicePin(pin >>> 0);
}

export function getCustomVars(): Uint8Array {
  return wasm.cmdGetCustomVars();
}

export function runCliCommand(text: string): Uint8Array {
  return wasm.cmdRunCliCommand(text);
}

export function mcrsCommand(sub: number, payload?: Uint8Array): Uint8Array {
  return wasm.cmdMcrsCommand(sub & 0xff, payload);
}

export function mcrsInfo(): Uint8Array {
  return wasm.cmdMcrsInfo();
}

export function sendPeerData(
  recipientPrefix: Uint8Array,
  appId: number,
  payload: Uint8Array,
  options: { attempt?: number; timestamp?: number } = {},
): Uint8Array {
  if (!Number.isInteger(appId) || appId <= 0 || appId > 0xffff) {
    throw new Error(`appId must be 1..65535, got ${appId}`);
  }
  return wasm.cmdSendPeerData(
    recipientPrefix,
    appId,
    payload,
    (options.attempt ?? 0) & 0xff,
    (options.timestamp ?? unixNow()) >>> 0,
  );
}

export function syncPeerData(): Uint8Array {
  return wasm.cmdSyncPeerData();
}

export function setCustomVar(name: string, value: string): Uint8Array {
  return wasm.cmdSetCustomVar(name, value);
}

export function setAutoAddConfig(config: number, maxHops?: number): Uint8Array {
  return wasm.cmdSetAutoAddConfig(config & 0xff, maxHops === undefined ? undefined : maxHops & 0xff);
}

export function getAutoAddConfig(): Uint8Array {
  return wasm.cmdGetAutoAddConfig();
}

export function getAllowedRepeatFreq(): Uint8Array {
  return wasm.cmdGetAllowedRepeatFreq();
}

export function setFloodScope(regionKey: Uint8Array | null): Uint8Array {
  return wasm.cmdSetFloodScope(regionKey ?? undefined);
}

export function setFloodUnscoped(): Uint8Array {
  return wasm.cmdSetFloodUnscoped();
}

export function setDefaultFloodScope(region: { name: string; key: Uint8Array } | null): Uint8Array {
  return wasm.cmdSetDefaultFloodScope(region?.name, region?.key);
}

export function getDefaultFloodScope(): Uint8Array {
  return wasm.cmdGetDefaultFloodScope();
}

export function encodedPathLen(path: Uint8Array, hashSize = 1): number {
  return wasm.cmdEncodedPathLen(path, hashSize);
}

export function sendRawData(path: Uint8Array, payload: Uint8Array, hashSize = 1): Uint8Array {
  return wasm.cmdSendRawData(path, payload, hashSize);
}

export function sendChannelData(
  channelIndex: number,
  dataType: number,
  payload: Uint8Array,
  path?: Uint8Array,
  hashSize = 1,
): Uint8Array {
  return wasm.cmdSendChannelData(channelIndex & 0xff, dataType & 0xffff, payload, path, hashSize);
}

export function exportPrivateKey(): Uint8Array {
  return wasm.cmdExportPrivateKey();
}

export function importPrivateKey(privateKey: Uint8Array): Uint8Array {
  return wasm.cmdImportPrivateKey(privateKey);
}

export const SIGN_CHUNK = 128;

export function signStart(): Uint8Array {
  return wasm.cmdSignStart();
}

export function signData(piece: Uint8Array): Uint8Array {
  return wasm.cmdSignData(piece);
}

export function signFinish(): Uint8Array {
  return wasm.cmdSignFinish();
}
