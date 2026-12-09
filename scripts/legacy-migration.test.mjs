import { readFileSync } from 'node:fs';
import { runInNewContext } from 'node:vm';
import assert from 'node:assert/strict';
import test from 'node:test';

// Execute the exact script served by the native Dev APK at the old storage origin.
const source = readFileSync(process.env.MIGRATOR_SOURCE || new URL(
  '../apps/android/app/src/main/java/dev/cm4ker/meshnet/app/session/CapacitorWebViewMigrator.kt',
  import.meta.url), 'utf8');
const radio = 'a'.repeat(64);
async function extract(mode, lsOnly = false) {
  const script = source.split('private val MIGRATION_' + (lsOnly ? 'LS_ONLY_' : '') + 'HTML = """')[1]
    .match(/<script>([\s\S]*?)<\/script>/)[1].replace('window.$BRIDGE_NAME', 'window.bridge');
  const events = [];
  const bridge = Object.fromEntries(['onDone', 'onError', 'onMessagesChunk', 'onRadioMeta', 'onLocalStorage']
    .map(name => [name, () => events.push(name)]));
  const rows = new Map([
    ['history:' + radio, {parts: 1}],
    ['messages:' + radio + ':000000', [{id: 'm-1', text: 'hello'}]],
  ]);
  if (mode === 'empty') rows.clear();
  if (mode === 'missing part') rows.delete('messages:' + radio + ':000000');
  if (mode === 'orphan part') rows.delete('history:' + radio);
  const read = result => { const r = {result}; queueMicrotask(() => r.onsuccess()); return r; };
  const store = {getAllKeys: () => read([...rows.keys()]), get: key => read(rows.get(key))};
  const db = {transaction: () => ({objectStore: () => store}),
    objectStoreNames: {contains: name => mode !== 'unexpected schema' && name === 'radios'}, close() {}};
  const indexedDB = {open() {
    const r = {result: db, transaction: {abort() {}}};
    queueMicrotask(() => {
      if (mode === 'unavailable') r.onerror();
      else if (mode === 'blocked') { r.onblocked?.(); r.onsuccess(); }
      else if (mode === 'absent') {
        r.onupgradeneeded({oldVersion: 0}); r.error = {name: 'AbortError'}; r.onerror();
      } else r.onsuccess();
    });
    return r;
  }};
  const localStorage = {get length() {
    if (mode === 'unreadable preferences') throw new Error('Storage unavailable');
    return 0;
  }};
  await runInNewContext(script, {window: {bridge}, localStorage, indexedDB});
  return events;
}
test('reads healthy history and completes', async () => {
  assert.deepEqual(await extract('healthy'), ['onLocalStorage', 'onRadioMeta', 'onMessagesChunk', 'onDone']);
});
for (const mode of ['empty', 'absent']) test(mode + ' history can complete', async () => {
  assert.deepEqual(await extract(mode), ['onLocalStorage', 'onDone']);
});
for (const mode of ['unavailable', 'blocked', 'missing part', 'orphan part', 'unexpected schema', 'unreadable preferences']) {
  test(mode + ' cannot be marked as migrated', async () => {
    const events = await extract(mode);
    assert.equal(events.at(-1), 'onError');
    assert.ok(!events.includes('onDone'));
  });
}
test('settings-only pass reports unreadable local storage', async () => {
  assert.deepEqual(await extract('unreadable preferences', true), ['onError']);
});
