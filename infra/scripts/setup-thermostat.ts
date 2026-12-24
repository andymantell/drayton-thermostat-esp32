/**
 * Creates a thermostat's certificate. The private key is made on this computer and never leaves
 * it. Loading the files onto the thermostat over USB will come with the thermostat firmware.
 */
import { existsSync, mkdirSync, writeFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import {
  AttachPolicyCommand,
  AttachThingPrincipalCommand,
  CreateCertificateFromCsrCommand,
  IoTClient,
  ListThingPrincipalsCommand,
  UpdateCertificateCommand,
} from '@aws-sdk/client-iot';
import { FLOORS, REGION } from '../lib/names.ts';
import { stackOutputs, usage } from './common.ts';
import { createKeyAndRequest } from './keys.ts';

const floor = FLOORS.find((name) => name === process.argv[2]);
const replace = process.argv[3] === '--replace';
if (!floor || (process.argv[3] && !replace)) {
  usage(`npm run setup-thermostat -- ${FLOORS.join('|')} [--replace]`);
}

const iot = new IoTClient({ region: REGION });
const outputs = await stackOutputs();
const folder = fileURLToPath(new URL(`../secrets/${floor}/`, import.meta.url));

const { principals: old = [] } = await iot.send(new ListThingPrincipalsCommand({ thingName: floor }));
if (!replace && (old.length > 0 || existsSync(folder))) {
  console.error(`${floor} already has a certificate. Add --replace to deactivate it and make a new one.`);
  process.exit(1);
}

const { privateKey, request } = await createKeyAndRequest(floor);

// Saved before AWS is asked for a certificate, so a certificate can't exist without its key.
mkdirSync(folder, { recursive: true, mode: 0o700 });
writeFileSync(`${folder}private.key`, privateKey, { mode: 0o600 });

const created = await iot.send(
  new CreateCertificateFromCsrCommand({ certificateSigningRequest: request, setAsActive: true }),
);
const certificateArn = created.certificateArn!;
writeFileSync(`${folder}certificate.crt`, created.certificatePem!, { mode: 0o600 });
await iot.send(new AttachPolicyCommand({ policyName: outputs.ThermostatIotPolicyName, target: certificateArn }));
await iot.send(new AttachThingPrincipalCommand({ thingName: floor, principal: certificateArn }));

for (const arn of old) {
  await iot.send(new UpdateCertificateCommand({ certificateId: arn.split('/').pop()!, newStatus: 'INACTIVE' }));
}

console.log(`Wrote private.key and certificate.crt to ${folder}`);
console.log(`Client ID: ${floor}\nServer:    ${outputs.IotEndpoint}, port 8883`);
if (old.length > 0) console.log(`Deactivated ${old.length} older certificate(s).`);
