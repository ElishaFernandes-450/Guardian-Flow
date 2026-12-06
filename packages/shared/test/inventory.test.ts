import test from 'node:test';
import assert from 'node:assert/strict';
import { deriveInventoryState, pairingSecondsLeft, INVENTORY_WINDOW_MS } from '../src/device-connection.ts';

const T0 = Date.parse('2026-12-06T10:00:00Z');
const iso = (ms: number) => new Date(ms).toISOString();

test('inventory: finalised is complete no matter the time', () => {
  assert.equal(deriveInventoryState(iso(T0 - 9e9), iso(T0 - 1), T0), 'complete');
});
test('inventory: not confirmed yet is pending', () => {
  assert.equal(deriveInventoryState(null, null, T0), 'pending');
});
test('inventory: pending inside the ten-minute window, overdue after (matches public.device_inventory_state)', () => {
  const confirmed = iso(T0);
  assert.equal(deriveInventoryState(confirmed, null, T0 + INVENTORY_WINDOW_MS), 'pending');   // boundary: now <= confirmed + 10 min
  assert.equal(deriveInventoryState(confirmed, null, T0 + INVENTORY_WINDOW_MS + 1), 'overdue');
});
test('inventory: an unreadable confirmation time is treated as pending, never as complete', () => {
  assert.equal(deriveInventoryState('not a date', null, T0), 'pending');
});
test('pairing countdown: counts down, never goes negative, tolerates missing or invalid times', () => {
  assert.equal(pairingSecondsLeft(iso(T0 + 90_500), T0), 90);
  assert.equal(pairingSecondsLeft(iso(T0 - 5_000), T0), 0);
  assert.equal(pairingSecondsLeft(null, T0), 0);
  assert.equal(pairingSecondsLeft('garbage', T0), 0);
});
