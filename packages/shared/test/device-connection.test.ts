import assert from 'node:assert/strict';
import { test } from 'node:test';
import { buildPairingUri, deniedPermissions, deriveConnectionState, formatPairingCode, normalizePairingCode, parsePairingInput, settingsSyncStatus } from '../src/device-connection.ts';

const NOW = Date.parse('2026-12-05T10:00:00Z');
const ago = (min: number) => new Date(NOW - min * 60_000).toISOString();

test('connection state thresholds', () => {
  assert.equal(deriveConnectionState('pending', null, NOW), 'pending');
  assert.equal(deriveConnectionState('revoked', ago(1), NOW), 'removed');
  assert.equal(deriveConnectionState('active', null, NOW), 'offline');
  assert.equal(deriveConnectionState('active', ago(5), NOW), 'online');
  assert.equal(deriveConnectionState('active', ago(30), NOW), 'online');
  assert.equal(deriveConnectionState('active', ago(31), NOW), 'delayed');
  assert.equal(deriveConnectionState('active', ago(360), NOW), 'delayed');
  assert.equal(deriveConnectionState('active', ago(361), NOW), 'offline');
  assert.equal(deriveConnectionState('active', 'garbage', NOW), 'offline');
});

test('pairing code normalisation matches the database rule', () => {
  assert.equal(normalizePairingCode('abcde-o1ilz'), 'ABCDE01112'.slice(0, 5) + '01' + '11' + 'Z');
  assert.equal(formatPairingCode('ABCDE12345'), 'ABCDE-12345');
});

test('QR payload round-trips and carries only the code', () => {
  const uri = buildPairingUri('abcde-12345');
  assert.equal(uri, 'guardianflow://pair?code=ABCDE12345');
  assert.equal(parsePairingInput(uri), 'ABCDE12345');
});

test('parsePairingInput accepts typed codes and rejects foreign or malformed input', () => {
  assert.equal(parsePairingInput(' abcde 12345 '), 'ABCDE12345');
  assert.equal(parsePairingInput('ABCDE-1234'), null);
  assert.equal(parsePairingInput('ABCDE123456'), null);
  assert.equal(parsePairingInput('https://evil.example/pair?code=ABCDE12345'), null);
  assert.equal(parsePairingInput('guardianflow://other?code=ABCDE12345'), null);
  assert.equal(parsePairingInput('guardianflow://pair'), null);
  assert.equal(parsePairingInput('guardianflow://pair?code='), null);
  assert.equal(parsePairingInput(''), null);
});

test('settings are only "applied" when the device reported the current version', () => {
  assert.equal(settingsSyncStatus(5, 5, 'online'), 'applied');
  assert.equal(settingsSyncStatus(5, 4, 'online'), 'behind');
  assert.equal(settingsSyncStatus(5, null, 'online'), 'unknown');
  assert.equal(settingsSyncStatus(5, 4, 'offline'), 'unreachable');
  assert.equal(settingsSyncStatus(5, null, 'offline'), 'unreachable');
  assert.equal(settingsSyncStatus(5, 5, 'pending'), 'unknown');
  assert.equal(settingsSyncStatus(5, 5, 'removed'), 'unknown');
});

test('only explicitly denied permissions are listed', () => {
  assert.deepEqual(deniedPermissions({ usage_access: true, accessibility: false, notifications: false }), [
    'Accessibility service (needed to block apps on Android)', 'Notifications']);
  assert.deepEqual(deniedPermissions({}), []);
  assert.deepEqual(deniedPermissions(null), []);
  assert.deepEqual(deniedPermissions({ mystery: false }), ['mystery']);
});
