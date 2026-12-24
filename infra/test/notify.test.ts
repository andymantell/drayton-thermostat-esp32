import { GetThingShadowCommand, IoTDataPlaneClient, ResourceNotFoundException, UpdateThingShadowCommand } from '@aws-sdk/client-iot-data-plane';
import { ParameterNotFound, SSMClient } from '@aws-sdk/client-ssm';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';

vi.mock('google-auth-library', () => ({
  JWT: class {
    getAccessToken = async () => ({ token: 'google-token' });
  },
}));

/** Shadows by "thing/shadow", updated the way AWS merges them. */
let shadows: Record<string, any>;
let hasKey: boolean;
let sent: { fid: string; data: Record<string, string>; android: object }[];
let reply: (fid: string) => Response;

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
    'household/phones': { state: { reported: { phones: { phoneA: {}, phoneB: {} } } } },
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
    return { Parameter: { Value: JSON.stringify({ project_id: 'proj', client_email: 'e', private_key: 'k' }) } };
  });
  vi.stubGlobal('fetch', async (_url: string, init: RequestInit) => {
    const { message } = JSON.parse(init.body as string);
    sent.push(message);
    return reply(message.fid);
  });
  vi.spyOn(console, 'warn').mockReturnValue();
  vi.spyOn(console, 'error').mockReturnValue();
  vi.resetModules();
  ({ handler } = await import('../lambda/notify.ts'));
});
afterEach(() => vi.restoreAllMocks());

const status = { shadow: 'status', thing: 'upstairs' };
const alerts = () => shadows['household/alerts']?.state.reported.upstairs;
const unregistered = () =>
  new Response(JSON.stringify({ error: { details: [{ errorCode: 'UNREGISTERED' }] } }), { status: 404 });

test('a cold warning reaches both phones once, then clears', async () => {
  shadows['upstairs/status'].state.reported.cold = 1;
  await handler(status);
  await handler(status);
  expect(sent.map((m) => m.fid)).toEqual(['phoneA', 'phoneB']);
  expect(sent[0]).toMatchObject({ data: { type: 'cold', temp: '98' }, android: { priority: 'HIGH', ttl: '86400s' } });
  expect(alerts()).toEqual({ cold: 1 });

  shadows['upstairs/status'].state.reported.cold = 0;
  await handler(status);
  expect(sent[2]).toMatchObject({ data: { type: 'cold_cleared' }, android: { priority: 'NORMAL' } });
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

test('without a Firebase key nothing is sent, and a fault is sent once there is one', async () => {
  hasKey = false;
  shadows['upstairs/status'].state.reported.error = 'sensor';
  await handler(status);
  expect(sent).toEqual([]);
  expect(alerts()).toBeUndefined();

  hasKey = true;
  await handler({ check: true });
  expect(sent).toHaveLength(2);
});

test('an uninstalled app is forgotten', async () => {
  reply = (fid) => (fid === 'phoneA' ? unregistered() : new Response('{}'));
  shadows['upstairs/status'].state.reported.cold = 1;
  await handler(status);
  expect(shadows['household/phones'].state.reported.phones).toEqual({ phoneB: {} });
  expect(alerts()).toEqual({ cold: 1 });
});

test('a wrong Firebase project does not forget the phones', async () => {
  reply = () => new Response('{"error":{"status":"NOT_FOUND"}}', { status: 404 });
  shadows['upstairs/status'].state.reported.cold = 1;
  await expect(handler(status)).rejects.toThrow('No phone could be reached');
  expect(Object.keys(shadows['household/phones'].state.reported.phones)).toHaveLength(2);
  expect(alerts()).toBeUndefined();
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
