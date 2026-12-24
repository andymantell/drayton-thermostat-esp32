/** Creates a login for the app, or gives an existing one a new password. */
import {
  AdminCreateUserCommand,
  CognitoIdentityProviderClient,
  UsernameExistsException,
} from '@aws-sdk/client-cognito-identity-provider';
import { AttachPolicyCommand, IoTClient } from '@aws-sdk/client-iot';
import { REGION } from '../lib/names.ts';
import { resetAndFindIdentity, stackOutputs, usage } from './common.ts';

const email = process.argv[2];
if (!email?.includes('@')) usage('npm run add-person -- someone@example.com');

const outputs = await stackOutputs();
const users = new CognitoIdentityProviderClient({ region: REGION });

try {
  await users.send(
    new AdminCreateUserCommand({
      UserPoolId: outputs.UserPoolId,
      Username: email,
      MessageAction: 'SUPPRESS',
      UserAttributes: [
        { Name: 'email', Value: email },
        { Name: 'email_verified', Value: 'true' },
      ],
    }),
  );
} catch (error) {
  if (!(error instanceof UsernameExistsException)) throw error;
  console.log('This person already has a login, so they are getting a new password.');
}

const { password, identityId } = await resetAndFindIdentity(users, outputs, email);
await new IoTClient({ region: REGION }).send(
  new AttachPolicyCommand({ policyName: outputs.AppUserIotPolicyName, target: identityId }),
);

console.log(`Email:    ${email}\nPassword: ${password}\n\nThe password isn't stored anywhere else, so note it now.`);
