import { describe, expect, test } from 'vitest';
import { dueAlerts, heating, overrideMessage, type Alerts, type Settings, type Status } from '../lambda/messages.ts';

const NOW = 1_800_000_000;
const HOUR = 3600;

const settings = (override: Partial<Settings['override']> = {}, mode = 'auto'): Settings => ({
  mode,
  override: { target: 210, until: NOW + HOUR, setAt: NOW - 10, by: 'device', ...override },
});
const none = settings({ until: 0 });

describe('override notifications', () => {
  const type = (before: Settings | undefined, after: Settings | undefined) =>
    overrideMessage('upstairs', before, after, NOW)?.data.type;

  test('a new override is sent, and expires with the override', () => {
    expect(overrideMessage('upstairs', none, settings(), NOW)).toEqual({
      data: {
        type: 'override',
        floor: 'upstairs',
        at: String(NOW),
        target: '210',
        until: String(NOW + HOUR),
        setAt: String(NOW - 10),
        by: 'device',
      },
      urgent: true,
      ttlSeconds: HOUR,
    });
  });

  test('the first report from a new thermostat', () => {
    expect(type(undefined, settings())).toBe('override');
    expect(type(undefined, none)).toBeUndefined();
    expect(type(undefined, undefined)).toBeUndefined();
  });

  test('a changed override is sent and an unchanged one is not', () => {
    expect(type(settings(), settings({ target: 220 }))).toBe('override');
    expect(type(settings(), settings({ until: NOW + 2 * HOUR }))).toBe('override');
    expect(type(settings(), settings())).toBeUndefined();
  });

  test('a cancelled override is cleared, quietly, with the time of the cancellation', () => {
    const message = overrideMessage('upstairs', settings(), settings({ until: 0, setAt: NOW - 1 }), NOW);
    expect(message?.data).toMatchObject({ type: 'override_cleared', setAt: String(NOW - 1) });
    expect(message?.urgent).toBe(false);
  });

  test('one that already ended is neither sent nor cleared', () => {
    expect(type(none, settings({ until: NOW - 1 }))).toBeUndefined();
    expect(type(settings({ until: NOW - 1 }), none)).toBeUndefined();
  });

  test('the master switch clears it, and an override while off is ignored', () => {
    expect(type(settings(), settings({}, 'off'))).toBe('override_cleared');
    expect(type(settings({ until: 0 }, 'off'), settings({}, 'off'))).toBeUndefined();
  });
});

describe('cold and fault messages', () => {
  const due = (status: Status, sent: Alerts = {}, lastSeen: number | undefined = NOW - 60) =>
    dueAlerts({ floor: 'downstairs', status, lastSeen, heating: 'off', sent, now: NOW }).map(
      ({ message, record }) => ({ type: message.data.type, fault: message.data.fault, record }),
    );

  test('nothing to say', () => {
    expect(due({ cold: 0, error: '' })).toEqual([]);
    expect(due({})).toEqual([]);
  });

  test('cold warnings are sent once per count, then cleared', () => {
    expect(due({ cold: 1, temp: 98 })).toEqual([{ type: 'cold', record: { cold: 1 } }]);
    expect(due({ cold: 1 }, { cold: 1 })).toEqual([]);
    expect(due({ cold: 2 }, { cold: 1 })).toEqual([{ type: 'cold', record: { cold: 2 } }]);
    expect(due({ cold: 0 }, { cold: 2 })).toEqual([{ type: 'cold_cleared', record: { cold: null } }]);
  });

  test('a failed sensor is sent once, alone or among other errors, then cleared', () => {
    const sent = [{ type: 'fault', fault: 'sensor', record: { sensor: true } }];
    expect(due({ error: 'sensor' })).toEqual(sent);
    expect(due({ error: 'settings,sensor' })).toEqual(sent);
    expect(due({ error: 'sensor' }, { sensor: true })).toEqual([]);
    expect(due({ error: '' }, { sensor: true })).toEqual([
      { type: 'fault_cleared', fault: 'sensor', record: { sensor: null } },
    ]);
  });

  test('invalid settings alone are not a fault message', () => {
    expect(due({ error: 'settings' })).toEqual([]);
  });

  test('offline is sent once after six hours, then cleared', () => {
    const seen = NOW - 6 * HOUR;
    expect(due({}, {}, seen + 1)).toEqual([]);
    expect(due({}, {}, seen)).toEqual([{ type: 'fault', fault: 'offline', record: { offline: seen } }]);
    expect(due({}, { offline: seen }, seen)).toEqual([]);
    expect(due({}, { offline: seen }, NOW)).toEqual([
      { type: 'fault_cleared', fault: 'offline', record: { offline: null } },
    ]);
  });

  test('a thermostat that has never connected is not offline', () => {
    const args = { floor: 'upstairs', status: {}, lastSeen: undefined, heating: 'off', sent: {}, now: NOW } as const;
    expect(dueAlerts(args)).toEqual([]);
  });

  test('heating follows what the app asked for', () => {
    expect(heating({ mode: 'auto' }, { mode: 'off' })).toBe('on');
    expect(heating({ mode: 'off' }, { mode: 'off' })).toBe('off');
    expect(heating({ mode: 'off' }, { mode: 'auto' })).toBe('off_unconfirmed');
    expect(heating(undefined, undefined)).toBe('off');
  });
});
