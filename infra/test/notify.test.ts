import { GetThingShadowCommand, IoTDataPlaneClient, ResourceNotFoundException, UpdateThingShadowCommand } from '@aws-sdk/client-iot-data-plane';
import { ParameterNotFound, SSMClient } from '@aws-sdk/client-ssm';
import { createPublicKey, verify } from 'node:crypto';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { generateVAPIDKeys } from 'web-push';
import { FakePhone } from './fake-phone.ts';

const keys = generateVAPIDKeys();
const phoneA = new FakePhone('phoneA');
const phoneB = new FakePhone('phoneB');

/** Shadows by "thing/shadow", updated the way AWS merges them. */
let shadows: Record<string, any>;
let hasKey: boolean;
let sent: { phone: string; data: Record<string, string>; headers: Headers }[];
let reply: (phone: string) => Response;

const merge = (target: any, change: any) => {
  for (const [key, value] of Object.entries(change)) {
    if (value === null) delete target[key];
    else if (typeof value === 'object' && !Array.isArray(value)) merge((target[key] ??= {}), value);
    else target[key] = value;
  }
};

let handler: typeof import('../lambda/notify.ts').handler;

beforeEach(async () => {
  const now = Date.now() / 1000;
  hasKey = true;
  sent = [];
  reply = () => new Response('{}');
  shadows = {
    'household/phones': { state: { reported: { phones: { idA: phoneA.registration, idB: phoneB.registration } } } },
    'upstairs/status': {
      state: { reported: { temp: 98, cold: 0, error: '' } },
      metadata: { reported: { uptime: { timestamp: now } } },
    },
    'upstairs/settings': { state: { desired: { mode: 'off' }, reported: { mode: 'off' } } },
  };
  vi.spyOn(IoTDataPlaneClient.prototype, 'send').mockImplementation(async (command: any) => {
    const key = `${command.input.thingName}/${command.input.shadowName}`;
    if (command instanceof GetThingShadowCommand) {
      if (!shadows[key]) throw new ResourceNotFoundException({ message: '', $metadata: {} });
      return { payload: new TextEncoder().encode(JSON.stringify(shadows[key])) };
    }
    if (command instanceof UpdateThingShadowCommand) {
      merge((shadows[key] ??= {}), JSON.parse(new TextDecoder().decode(command.input.payload as Uint8Array)));
    }
    return {};
  });
  vi.spyOn(SSMClient.prototype, 'send').mockImplementation(async () => {
    if (!hasKey) throw new ParameterNotFound({ message: '', $metadata: {} });
    return { Parameter: { Value: JSON.stringify(keys) } };
  });
  vi.stubGlobal('fetch', async (url: string, init: RequestInit) => {
    const phone = [phoneA, phoneB].find(({ registration }) => registration.endpoint === url)!;
    const data = JSON.parse(phone.decrypt(init.body as Uint8Array));
    sent.push({ phone: phone.name, data, headers: new Headers(init.headers) });
    return reply(phone.name);
  });
  vi.spyOn(console, 'warn').mockReturnValue();
  vi.spyOn(console, 'error').mockReturnValue();
  vi.resetModules();
  ({ handler } = await import('../lambda/notify.ts'));
});
afterEach(() => vi.restoreAllMocks());

const status = { shadow: 'status', thing: 'upstairs' };
const alerts = () => shadows['household/alerts']?.state.reported.upstairs;
const phones = () => Object.keys(shadows['household/phones'].state.reported.phones);

test('a cold warning reaches both phones once, then clears', async () => {
  shadows['upstairs/status'].state.reported.cold = 1;
  await handler(status);
  await handler(status);
  expect(sent.map((m) => m.phone)).toEqual(['phoneA', 'phoneB']);
  expect(sent[0]!.data).toMatchObject({ type: 'cold', temp: '98' });
  expect(sent[0]!.headers.get('urgency')).toBe('high');
  expect(sent[0]!.headers.get('ttl')).toBe('86400');
  expect(alerts()).toEqual({ cold: 1 });

  shadows['upstairs/status'].state.reported.cold = 0;
  await handler(status);
  expect(sent[2]!.data).toMatchObject({ type: 'cold_cleared' });
  expect(sent[2]!.headers.get('urgency')).toBe('normal');
  expect(alerts()).toEqual({});
});

test('an override change is sent from the settings rule', async () => {
  const until = Math.floor(Date.now() / 1000) + 3600;
  const override = { target: 210, until, setAt: 1, by: 'app' };
  await handler({
    shadow: 'settings',
    thing: 'upstairs',
    previous: { state: { reported: { mode: 'auto' } } },
    current: { state: { reported: { mode: 'auto', override } } },
  });
  expect(sent).toHaveLength(2);
  expect(sent[0]!.data).toMatchObject({ type: 'override', floor: 'upstairs', target: '210', by: 'app' });
});

test('the hourly check finds an offline thermostat and copes with one that never connected', async () => {
  shadows['upstairs/status'].metadata.reported.uptime.timestamp -= 7 * 3600;
  await handler({ check: true });
  await handler({ check: true });
  expect(sent.map((m) => m.data.fault)).toEqual(['offline', 'offline']);
  expect(sent[0]!.data).toMatchObject({ heating: 'off', floor: 'upstairs' });
});

test('messages are signed for Google with our key', async () => {
  shadows['upstairs/status'].state.reported.cold = 1;
  await handler(status);
  const [, token, key] = sent[0]!.headers.get('authorization')!.match(/^vapid t=(.+), k=(.+)$/)!;
  expect(key).toBe(keys.publicKey);

  const [header, claims, signature] = token!.split('.') as [string, string, string];
  expect(JSON.parse(Buffer.from(claims, 'base64url').toString()).aud).toBe('https://fcm.googleapis.com');
  const point = Buffer.from(keys.publicKey, 'base64url');
  const [x, y] = [point.subarray(1, 33), point.subarray(33)].map((part) => part.toString('base64url'));
  const publicKey = createPublicKey({ key: { kty: 'EC', crv: 'P-256', x, y }, format: 'jwk' });
  const signed = Buffer.from(`${header}.${claims}`);
  expect(
    verify('sha256', signed, { key: publicKey, dsaEncoding: 'ieee-p1363' }, Buffer.from(signature, 'base64url')),
  ).toBe(true);
});

test('without a key pair nothing is sent, and a fault is sent once there is one', async () => {
  hasKey = false;
  shadows['upstairs/status'].state.reported.error = 'sensor';
  await handler(status);
  expect(sent).toEqual([]);
  expect(alerts()).toBeUndefined();

  hasKey = true;
  await handler({ check: true });
  expect(sent).toHaveLength(2);
});

test.each([404, 410])('an uninstalled app is forgotten (%i)', async (code) => {
  reply = (phone) => new Response('', { status: phone === 'phoneA' ? code : 201 });
  shadows['upstairs/status'].state.reported.cold = 1;
  await handler(status);
  expect(phones()).toEqual(['idB']);
  expect(alerts()).toEqual({ cold: 1 });
});

test('a rejected signature does not forget the phones', async () => {
  reply = () => new Response('', { status: 403 });
  shadows['upstairs/status'].state.reported.cold = 1;
  await expect(handler(status)).rejects.toThrow('No phone could be reached');
  expect(phones()).toHaveLength(2);
  expect(alerts()).toBeUndefined();
});

test.each([
  ['is empty', {}],
  ['has damaged keys', { ...phoneA.registration, p256dh: 'AAAA' }],
  ['is not at Google', { ...phoneA.registration, endpoint: 'https://example.com/push' }],
])('a registration that %s does not stop the other phone', async (_, registration) => {
  shadows['household/phones'].state.reported.phones.idA = registration;
  shadows['upstairs/status'].state.reported.cold = 1;
  await handler(status);
  expect(sent.map((m) => m.phone)).toEqual(['phoneB']);
  expect(alerts()).toEqual({ cold: 1 });
});

test('a temporary Google error is retried', async () => {
  let failures = 2;
  reply = () => (failures-- > 0 ? new Response('', { status: 503 }) : new Response('{}'));
  shadows['upstairs/status'].state.reported.cold = 1;
  await handler(status);
  expect(sent).toHaveLength(4);
  expect(alerts()).toEqual({ cold: 1 });
});

test('other things in the AWS account are ignored', async () => {
  await handler({ shadow: 'status', thing: 'garage' });
  expect(IoTDataPlaneClient.prototype.send).not.toHaveBeenCalled();
});
