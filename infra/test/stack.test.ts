import { App } from 'aws-cdk-lib';
import { Match, Template } from 'aws-cdk-lib/assertions';
import { beforeAll, expect, test } from 'vitest';
import { REGION } from '../lib/names.ts';
import { ThermostatStack } from '../lib/thermostat-stack.ts';

let template: Template;
beforeAll(() => {
  // Skips bundling the function, which `npm run synth` covers.
  const app = new App({ context: { 'aws:cdk:bundling-stacks': [] } });
  template = Template.fromStack(new ThermostatStack(app, 'Thermostat', { env: { region: REGION } }));
}, 60_000);

/** Resolves CloudFormation joins to plain text with a made-up account number. */
const text = (value: any): any => {
  if (Array.isArray(value)) return value.map(text);
  if (value?.['Fn::Join']) return value['Fn::Join'][1].map(text).join('');
  if (value?.Ref === 'AWS::AccountId') return '123456789012';
  if (value && typeof value === 'object') return Object.fromEntries(Object.entries(value).map(([k, v]) => [k, text(v)]));
  return value;
};
const iotPolicies = () =>
  Object.entries(template.findResources('AWS::IoT::Policy')).map(([id, r]) => ({ id, document: text(r.Properties.PolicyDocument) }));

test('IoT policies fit the 2,048 character limit', () => {
  expect(iotPolicies()).toHaveLength(2);
  for (const { document } of iotPolicies()) expect(JSON.stringify(document).length).toBeLessThan(2048);
});

test('a thermostat can only reach its own shadows and cannot delete them', () => {
  const { document } = iotPolicies().find(({ id }) => id.startsWith('ThermostatPolicy'))!;
  const resources = document.Statement.flatMap((s: any) => s.Resource);
  for (const resource of resources) expect(resource).toContain('${iot:Connection.Thing.ThingName}');
  expect(JSON.stringify(document)).not.toContain('delete');
});

test('the app can read everything it shows but change only settings and phones', () => {
  const prefix = `arn:aws:iot:${REGION}:123456789012:thing/`;
  const writable = [`${prefix}upstairs/settings`, `${prefix}downstairs/settings`, `${prefix}household/phones`];
  const { document } = iotPolicies().find(({ id }) => id.startsWith('AppUserPolicy'))!;
  const [read, write] = document.Statement;
  expect(read).toMatchObject({ Action: 'iot:GetThingShadow' });
  expect(read.Resource).toHaveLength(7);
  expect(write).toMatchObject({ Action: 'iot:UpdateThingShadow', Resource: writable });

  const role = Object.entries(template.findResources('AWS::IAM::Role')).find(([id]) => id.startsWith('AppRole'))![1];
  expect(text(role.Properties.Policies[0].PolicyDocument.Statement).map(({ Action, Resource }: any) => ({ Action, Resource }))).toEqual([
    { Action: read.Action, Resource: read.Resource },
    { Action: write.Action, Resource: write.Resource },
  ]);
});

test('nobody can sign up or use the app as a guest', () => {
  template.hasResourceProperties('AWS::Cognito::UserPool', { AdminCreateUserConfig: { AllowAdminCreateUserOnly: true } });
  template.hasResourceProperties('AWS::Cognito::IdentityPool', { AllowUnauthenticatedIdentities: false });
});

test('people stay signed in for a year', () => {
  template.hasResourceProperties('AWS::Cognito::UserPoolClient', {
    RefreshTokenValidity: 365 * 24 * 60,
    TokenValidityUnits: { RefreshToken: 'minutes' },
    GenerateSecret: false,
  });
});

test('the billing alert is left out unless an email address is given', () => {
  template.hasResource('AWS::Budgets::Budget', { Condition: 'HasAlertEmail' });
  template.hasParameter('AlertEmail', { Default: '' });
});

test('the app has the outputs it needs', () => {
  for (const name of ['Region', 'IotEndpoint', 'UserPoolId', 'UserPoolClientId', 'IdentityPoolId']) {
    template.hasOutput(name, Match.anyValue());
  }
});
