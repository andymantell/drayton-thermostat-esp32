/**
 * Sends notifications to the phones. Runs when a thermostat reports a change that may need one,
 * and every hour to look for thermostats that have gone quiet.
 */
import {
  GetThingShadowCommand,
  IoTDataPlaneClient,
  ResourceNotFoundException,
  UpdateThingShadowCommand,
} from '@aws-sdk/client-iot-data-plane';
import { GetParameterCommand, ParameterNotFound, SSMClient } from '@aws-sdk/client-ssm';
import {
  ALERTS_SHADOW,
  FIREBASE_KEY_PARAMETER,
  FLOORS,
  HOUSEHOLD,
  PHONES_SHADOW,
  type Floor,
} from '../lib/names.ts';
import { accessTokens, sendToPhone, type ServiceAccount } from './fcm.ts';
import { dueAlerts, heating, overrideMessage, type Alerts, type Message, type Settings, type Status } from './messages.ts';

interface Shadow<T> {
  state?: { desired?: T; reported?: T };
  metadata?: { reported?: Record<string, { timestamp?: number }> };
}

/** From the two AWS IoT rules, or `check` from the hourly timer. */
export interface NotifyEvent {
  check?: boolean;
  thing?: string;
  shadow?: string;
  previous?: Shadow<Settings>;
  current?: Shadow<Settings>;
}

const iot = new IoTDataPlaneClient({ endpoint: `https://${process.env.IOT_ENDPOINT}` });
const ssm = new SSMClient();

async function readShadow<T>(thingName: string, shadowName: string): Promise<Shadow<T>> {
  try {
    const { payload } = await iot.send(new GetThingShadowCommand({ thingName, shadowName }));
    return JSON.parse(new TextDecoder().decode(payload)) as Shadow<T>;
  } catch (error) {
    if (error instanceof ResourceNotFoundException) return {};
    throw error;
  }
}

async function updateReported(shadowName: string, reported: object): Promise<void> {
  const payload = new TextEncoder().encode(JSON.stringify({ state: { reported } }));
  await iot.send(new UpdateThingShadowCommand({ thingName: HOUSEHOLD, shadowName, payload }));
}

let firebase: { projectId: string; token: () => Promise<string> } | undefined;

/** Undefined until Andy has created the Firebase project and stored its key. */
async function connectFirebase() {
  if (firebase) return firebase;
  try {
    const { Parameter } = await ssm.send(
      new GetParameterCommand({ Name: FIREBASE_KEY_PARAMETER, WithDecryption: true }),
    );
    const account = JSON.parse(Parameter?.Value ?? '') as ServiceAccount;
    firebase = { projectId: account.project_id, token: accessTokens(account) };
    return firebase;
  } catch (error) {
    if (error instanceof ParameterNotFound) return undefined;
    // Parse errors can quote their input, which here is a private key.
    if (error instanceof SyntaxError) throw new Error(`${FIREBASE_KEY_PARAMETER} is not valid JSON`);
    throw error;
  }
}

/** True if at least one phone was reached. */
async function sendToAll(message: Message): Promise<boolean> {
  const connection = await connectFirebase();
  if (!connection) {
    console.warn(`Not sent, because ${FIREBASE_KEY_PARAMETER} doesn't exist yet: ${message.data.type}`);
    return false;
  }
  const { state } = await readShadow<{ phones?: Record<string, unknown> }>(HOUSEHOLD, PHONES_SHADOW);
  const fids = Object.keys(state?.reported?.phones ?? {});
  if (fids.length === 0) {
    console.warn(`Not sent, because no phones are registered: ${message.data.type}`);
    return false;
  }

  const token = await connection.token();
  const outcomes = await Promise.all(fids.map((fid) => sendToPhone(connection.projectId, token, fid, message)));

  const gone = fids.filter((_, i) => outcomes[i] === 'gone');
  if (gone.length > 0) {
    await updateReported(PHONES_SHADOW, { phones: Object.fromEntries(gone.map((fid) => [fid, null])) });
  }
  if (outcomes.includes('sent')) return true;
  // Failing makes Lambda try again. If one phone was reached, a retry would only repeat it there.
  if (outcomes.includes('failed')) throw new Error(`No phone could be reached: ${message.data.type}`);
  return false;
}

async function checkFloor(floor: Floor, now: number): Promise<void> {
  const [status, settings, alerts] = await Promise.all([
    readShadow<Status>(floor, 'status'),
    readShadow<Settings>(floor, 'settings'),
    readShadow<Partial<Record<Floor, Alerts>>>(HOUSEHOLD, ALERTS_SHADOW),
  ]);

  const due = dueAlerts({
    floor,
    status: status.state?.reported ?? {},
    lastSeen: status.metadata?.reported?.uptime?.timestamp,
    heating: heating(settings.state?.desired, settings.state?.reported),
    sent: alerts.state?.reported?.[floor] ?? {},
    now,
  });
  for (const { message, record } of due) {
    // Recorded only once sent, so the hourly check picks up anything that was missed.
    if (await sendToAll(message)) await updateReported(ALERTS_SHADOW, { [floor]: record });
  }
}

export async function handler(event: NotifyEvent): Promise<void> {
  const now = Math.floor(Date.now() / 1000);

  if (event.check) {
    const results = await Promise.allSettled(FLOORS.map((floor) => checkFloor(floor, now)));
    const failed = results.filter((result) => result.status === 'rejected');
    if (failed.length > 0) throw new AggregateError(failed.map((result) => result.reason), 'Hourly check failed');
    return;
  }

  const floor = FLOORS.find((name) => name === event.thing);
  if (!floor) return; // Another thing in the same AWS account.

  if (event.shadow === 'settings') {
    const message = overrideMessage(floor, event.previous?.state?.reported, event.current?.state?.reported, now);
    if (message) await sendToAll(message);
  } else if (event.shadow === 'status') {
    await checkFloor(floor, now);
  }
}
