/** Deletes a login, its permissions and its phones. */
import { CognitoIdentityClient, DeleteIdentitiesCommand } from '@aws-sdk/client-cognito-identity';
import { AdminDeleteUserCommand, CognitoIdentityProviderClient } from '@aws-sdk/client-cognito-identity-provider';
import { DetachPolicyCommand, IoTClient } from '@aws-sdk/client-iot';
import {
  GetThingShadowCommand,
  IoTDataPlaneClient,
  ResourceNotFoundException,
  UpdateThingShadowCommand,
} from '@aws-sdk/client-iot-data-plane';
import { HOUSEHOLD, PHONES_SHADOW, REGION } from '../lib/names.ts';
import { resetAndFindIdentity, stackOutputs, usage } from './common.ts';

const email = process.argv[2];
if (!email?.includes('@')) usage('npm run remove-person -- someone@example.com');

const outputs = await stackOutputs();
const users = new CognitoIdentityProviderClient({ region: REGION });
const { identityId } = await resetAndFindIdentity(users, outputs, email);

await new IoTClient({ region: REGION }).send(
  new DetachPolicyCommand({ policyName: outputs.AppUserIotPolicyName, target: identityId }),
);
await new CognitoIdentityClient({ region: REGION }).send(
  new DeleteIdentitiesCommand({ IdentityIdsToDelete: [identityId] }),
);

const shadows = new IoTDataPlaneClient({ region: REGION, endpoint: `https://${outputs.IotEndpoint}` });
const shadow = { thingName: HOUSEHOLD, shadowName: PHONES_SHADOW };
let phones: Record<string, { identityId?: string }> = {};
try {
  const { payload } = await shadows.send(new GetThingShadowCommand(shadow));
  phones = JSON.parse(new TextDecoder().decode(payload)).state?.reported?.phones ?? {};
} catch (error) {
  if (!(error instanceof ResourceNotFoundException)) throw error;
}
const theirs = Object.keys(phones).filter((fid) => phones[fid]?.identityId === identityId);
if (theirs.length > 0) {
  const reported = { phones: Object.fromEntries(theirs.map((fid) => [fid, null])) };
  await shadows.send(
    new UpdateThingShadowCommand({
      ...shadow,
      payload: new TextEncoder().encode(JSON.stringify({ state: { reported } })),
    }),
  );
}

// Last, so that a failure above can be put right by running this again.
await users.send(new AdminDeleteUserCommand({ UserPoolId: outputs.UserPoolId, Username: email }));
console.log(`Removed ${email} and ${theirs.length} phone(s). A phone that is signed in loses access within an hour.`);
