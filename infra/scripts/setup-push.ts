/**
 * Makes the key pair that signs notifications and stores it encrypted in AWS. The private key is
 * never shown or written to this computer. Prints the public key, which the app needs.
 */
import { GetParameterCommand, ParameterNotFound, PutParameterCommand, SSMClient } from '@aws-sdk/client-ssm';
import { generateVAPIDKeys } from 'web-push';
import type { PushKeys } from '../lambda/push.ts';
import { PUSH_KEYS_PARAMETER, REGION } from '../lib/names.ts';
import { usage } from './common.ts';

const replace = process.argv[2] === '--replace';
if (process.argv[2] && !replace) usage('npm run setup-push [-- --replace]');

const ssm = new SSMClient({ region: REGION });

async function existing(): Promise<PushKeys | undefined> {
  try {
    const { Parameter } = await ssm.send(new GetParameterCommand({ Name: PUSH_KEYS_PARAMETER, WithDecryption: true }));
    return JSON.parse(Parameter!.Value!) as PushKeys;
  } catch (error) {
    if (error instanceof ParameterNotFound) return undefined;
    throw error;
  }
}

let keys = replace ? undefined : await existing();
if (keys) {
  console.log('A key pair is already stored. Add --replace to make a new one.');
} else {
  keys = generateVAPIDKeys();
  await ssm.send(
    new PutParameterCommand({
      Name: PUSH_KEYS_PARAMETER,
      Type: 'SecureString',
      Value: JSON.stringify(keys),
      Overwrite: replace,
    }),
  );
  console.log('Stored a new key pair.');
  if (replace) console.log('Phones get no notifications until the app has the new public key and has been opened.');
}
console.log(`Public key for the app: ${keys.publicKey}`);
