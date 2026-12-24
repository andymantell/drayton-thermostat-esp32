/**
 * Decides which notifications are due. No AWS or Google calls, so it can be tested by itself.
 * README.md describes the messages for the app.
 */
import type { Floor } from '../lib/names.ts';

export interface Override {
  target: number;
  until: number;
  setAt: number;
  by: string;
}

export interface Settings {
  mode?: string;
  override?: Override;
}

export interface Status {
  temp?: number;
  cold?: number;
  error?: string;
}

/** What each floor's phones have already been told. Kept in the `alerts` shadow. */
export interface Alerts {
  cold?: number;
  sensor?: boolean;
  /** When the thermostat was last seen, as sent in the offline message. */
  offline?: number;
}

/** Sent to the phone as JSON. Every value is a string. */
export type Data = Record<string, string>;

export interface Message {
  data: Data;
  /** High priority wakes a sleeping phone. */
  urgent: boolean;
  ttlSeconds: number;
}

export interface Alert {
  message: Message;
  /** The change to `alerts` once this has been sent. null removes a key. */
  record: { [K in keyof Alerts]: Alerts[K] | null };
}

const DAY = 24 * 60 * 60;
export const OFFLINE_AFTER = 6 * 60 * 60;

const show = (data: Data, ttlSeconds = DAY): Message => ({ data, urgent: true, ttlSeconds });
const clear = (data: Data): Message => ({ data, urgent: false, ttlSeconds: 7 * DAY });

/** The override that the thermostat is really applying, if any. */
function active(settings: Settings | undefined, now: number): Override | undefined {
  const override = settings?.override;
  return settings?.mode === 'auto' && override && override.until > now ? override : undefined;
}

/** Compares a thermostat's reported settings before and after an update. */
export function overrideMessage(
  floor: Floor,
  previous: Settings | undefined,
  current: Settings | undefined,
  now: number,
): Message | undefined {
  const before = active(previous, now);
  const after = active(current, now);

  if (after) {
    const same =
      before && before.target === after.target && before.until === after.until && before.setAt === after.setAt;
    if (same) return undefined;
    return show(
      {
        type: 'override',
        floor,
        at: String(now),
        target: String(after.target),
        until: String(after.until),
        setAt: String(after.setAt),
        by: String(after.by),
      },
      after.until - now,
    );
  }
  // An override that simply ran out needs no message: the phone removes it by itself.
  if (!before) return undefined;
  const setAt = Math.max(before.setAt, current?.override?.setAt ?? 0);
  return clear({ type: 'override_cleared', floor, at: String(now), setAt: String(setAt) });
}

/** `error` holds comma-separated codes. Only a failed sensor is worth a notification. */
function sensorFailed(status: Status): boolean {
  return (status.error ?? '').split(',').includes('sensor');
}

/** Whether the heating is on, taken from what the app asked for. */
export function heating(desired: Settings | undefined, reported: Settings | undefined): string {
  if (desired?.mode === 'auto') return 'on';
  return reported?.mode === 'auto' ? 'off_unconfirmed' : 'off';
}

/** Compares a floor's state with what the phones have been told. */
export function dueAlerts(input: {
  floor: Floor;
  status: Status;
  lastSeen: number | undefined;
  heating: string;
  sent: Alerts;
  now: number;
}): Alert[] {
  const { floor, status, lastSeen, sent, now } = input;
  const due: Alert[] = [];
  const at = String(now);

  const cold = status.cold ?? 0;
  if (cold > 0 && cold !== sent.cold) {
    due.push({
      message: show({ type: 'cold', floor, at, temp: String(status.temp ?? '') }),
      record: { cold },
    });
  } else if (cold === 0 && sent.cold) {
    due.push({ message: clear({ type: 'cold_cleared', floor, at }), record: { cold: null } });
  }

  const failed = sensorFailed(status);
  if (failed && !sent.sensor) {
    due.push({
      message: show({ type: 'fault', fault: 'sensor', floor, at, heating: input.heating }),
      record: { sensor: true },
    });
  } else if (!failed && sent.sensor) {
    due.push({ message: clear({ type: 'fault_cleared', fault: 'sensor', floor, at }), record: { sensor: null } });
  }

  // A thermostat that has never connected isn't offline, it just isn't set up yet.
  if (lastSeen !== undefined) {
    const offline = now - lastSeen >= OFFLINE_AFTER;
    if (offline && sent.offline === undefined) {
      due.push({
        message: show({
          type: 'fault',
          fault: 'offline',
          floor,
          at,
          heating: input.heating,
          since: String(lastSeen),
        }),
        record: { offline: lastSeen },
      });
    } else if (!offline && sent.offline !== undefined) {
      due.push({ message: clear({ type: 'fault_cleared', fault: 'offline', floor, at }), record: { offline: null } });
    }
  }
  return due;
}
