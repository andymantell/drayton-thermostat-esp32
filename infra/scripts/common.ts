import { randomInt } from 'node:crypto';
import { CloudFormationClient, DescribeStacksCommand } from '@aws-sdk/client-cloudformation';
import {
  CognitoIdentityClient,
  GetIdCommand,
} from '@aws-sdk/client-cognito-identity';
import {
  AdminInitiateAuthCommand,
  AdminSetUserPasswordCommand,
  type CognitoIdentityProviderClient,
} from '@aws-sdk/client-cognito-identity-provider';
import { REGION, STACK_NAME } from '../lib/names.ts';

export type Outputs = Record<
  | 'Region'
  | 'IotEndpoint'
  | 'UserPoolId'
  | 'UserPoolClientId'
  | 'IdentityPoolId'
  | 'AppUserIotPolicyName'
  | 'ThermostatIotPolicyName',
  string
>;

export async function stackOutputs(): Promise<Outputs> {
  const { Stacks } = await new CloudFormationClient({ region: REGION }).send(
    new DescribeStacksCommand({ StackName: STACK_NAME }),
  );
  return Object.fromEntries((Stacks?.[0]?.Outputs ?? []).map((o) => [o.OutputKey, o.OutputValue])) as Outputs;
}

export function randomPassword(): string {
  // No letters or digits that are easily confused when typed on a phone.
  const sets = ['abcdefghjkmnpqrstuvwxyz', 'ABCDEFGHJKLMNPQRSTUVWXYZ', '23456789', '-_!'];
  const pick = (set: string) => set[randomInt(set.length)]!;
  const characters = [...sets.map(pick), ...Array.from({ length: 14 }, () => pick(sets.slice(0, 3).join('')))];
  for (let i = characters.length - 1; i > 0; i--) {
    const j = randomInt(i + 1);
    [characters[i], characters[j]] = [characters[j]!, characters[i]!];
  }
  return characters.join('');
}

/** Sets a new password, then signs in with it to find the person's identity ID. */
export async function resetAndFindIdentity(
  users: CognitoIdentityProviderClient,
  outputs: Outputs,
  email: string,
): Promise<{ password: string; identityId: string }> {
  const password = randomPassword();
  await users.send(
    new AdminSetUserPasswordCommand({
      UserPoolId: outputs.UserPoolId,
      Username: email,
      Password: password,
      Permanent: true,
    }),
  );
  const { AuthenticationResult } = await users.send(
    new AdminInitiateAuthCommand({
      UserPoolId: outputs.UserPoolId,
      ClientId: outputs.UserPoolClientId,
      AuthFlow: 'ADMIN_USER_PASSWORD_AUTH',
      AuthParameters: { USERNAME: email, PASSWORD: password },
    }),
  );
  const { IdentityId } = await new CognitoIdentityClient({ region: REGION }).send(
    new GetIdCommand({
      IdentityPoolId: outputs.IdentityPoolId,
      Logins: { [`cognito-idp.${REGION}.amazonaws.com/${outputs.UserPoolId}`]: AuthenticationResult!.IdToken! },
    }),
  );
  return { password, identityId: IdentityId! };
}

export function usage(text: string): never {
  console.error(`Usage: ${text}`);
  process.exit(1);
}
