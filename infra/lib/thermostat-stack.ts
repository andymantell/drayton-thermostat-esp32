import { fileURLToPath } from 'node:url';
import {
  Aws,
  CfnCondition,
  CfnOutput,
  CfnParameter,
  Duration,
  Fn,
  RemovalPolicy,
  Stack,
  type StackProps,
} from 'aws-cdk-lib';
import * as budgets from 'aws-cdk-lib/aws-budgets';
import * as cognito from 'aws-cdk-lib/aws-cognito';
import * as events from 'aws-cdk-lib/aws-events';
import * as targets from 'aws-cdk-lib/aws-events-targets';
import * as iam from 'aws-cdk-lib/aws-iam';
import * as iot from 'aws-cdk-lib/aws-iot';
import * as lambda from 'aws-cdk-lib/aws-lambda';
import { NodejsFunction, OutputFormat } from 'aws-cdk-lib/aws-lambda-nodejs';
import * as logs from 'aws-cdk-lib/aws-logs';
import * as cr from 'aws-cdk-lib/custom-resources';
import type { Construct } from 'constructs';
import {
  ALERTS_SHADOW,
  FIREBASE_KEY_PARAMETER,
  FLOORS,
  FLOOR_SHADOWS,
  HOUSEHOLD,
  PHONES_SHADOW,
} from './names.ts';

const POLICY_VERSION = '2012-10-17';

export class ThermostatStack extends Stack {
  constructor(scope: Construct, id: string, props?: StackProps) {
    super(scope, id, props);

    for (const name of [...FLOORS, HOUSEHOLD]) {
      new iot.CfnThing(this, `Thing-${name}`, { thingName: name });
    }

    const thermostatPolicy = this.thermostatPolicy();
    const endpoint = this.iotEndpoint();
    const signIn = this.signIn();
    this.notifications(endpoint);
    this.billingAlert();

    const output = (name: string, value: string, description: string) =>
      new CfnOutput(this, name, { value, description });

    output('Region', this.region, 'App and thermostats: AWS region');
    output('IotEndpoint', endpoint, 'App and thermostats: host name for shadows and MQTT');
    output('UserPoolId', signIn.userPoolId, 'App: Cognito user pool');
    output('UserPoolClientId', signIn.userPoolClientId, 'App: Cognito app client');
    output('IdentityPoolId', signIn.identityPoolId, 'App: Cognito identity pool');
    output('AppUserIotPolicyName', signIn.iotPolicyName, 'Scripts: IoT policy for each person');
    output('ThermostatIotPolicyName', thermostatPolicy, 'Scripts: IoT policy for each thermostat');
  }

  private shadowArns(thing: string, shadows: readonly string[]): string[] {
    return shadows.map((shadow) => `arn:aws:iot:${this.region}:${this.account}:thing/${thing}/${shadow}`);
  }

  /** Lets a thermostat reach its own three shadows and nothing else. */
  private thermostatPolicy(): string {
    const arn = (kind: string, path: string) => `arn:aws:iot:${this.region}:${this.account}:${kind}/${path}`;
    // AWS IoT fills this in from the certificate and the client ID when the thermostat connects.
    const thing = '${iot:Connection.Thing.ThingName}';
    const shadow = `$aws/things/${thing}/shadow/name`;

    const policy = new iot.CfnPolicy(this, 'ThermostatPolicy', {
      policyDocument: {
        Version: POLICY_VERSION,
        Statement: [
          {
            Effect: 'Allow',
            Action: 'iot:Connect',
            Resource: arn('client', thing),
            Condition: { Bool: { 'iot:Connection.Thing.IsAttached': ['true'] } },
          },
          {
            Effect: 'Allow',
            Action: 'iot:Publish',
            Resource: FLOOR_SHADOWS.flatMap((name) => [
              arn('topic', `${shadow}/${name}/get`),
              arn('topic', `${shadow}/${name}/update`),
            ]),
          },
          { Effect: 'Allow', Action: 'iot:Subscribe', Resource: arn('topicfilter', `${shadow}/*`) },
          { Effect: 'Allow', Action: 'iot:Receive', Resource: arn('topic', `${shadow}/*`) },
        ],
      },
    });
    return policy.ref;
  }

  /** CloudFormation has no attribute for the account's IoT host name, so ask for it once. */
  private iotEndpoint(): string {
    const call: cr.AwsSdkCall = {
      service: 'Iot',
      action: 'DescribeEndpoint',
      parameters: { endpointType: 'iot:Data-ATS' },
      physicalResourceId: cr.PhysicalResourceId.of('iot-endpoint'),
    };
    const lookup = new cr.AwsCustomResource(this, 'IotEndpointLookup', {
      onCreate: call,
      onUpdate: call,
      installLatestAwsSdk: false,
      policy: cr.AwsCustomResourcePolicy.fromStatements([
        new iam.PolicyStatement({ actions: ['iot:DescribeEndpoint'], resources: ['*'] }),
      ]),
      logGroup: new logs.LogGroup(this, 'IotEndpointLookupLogs', {
        retention: logs.RetentionDays.ONE_MONTH,
        removalPolicy: RemovalPolicy.DESTROY,
      }),
    });
    return lookup.getResponseField('endpointAddress');
  }

  private signIn() {
    const userPool = new cognito.UserPool(this, 'People', {
      selfSignUpEnabled: false,
      signInAliases: { email: true },
      signInCaseSensitive: false,
      accountRecovery: cognito.AccountRecovery.EMAIL_ONLY,
      passwordPolicy: { minLength: 12 },
      // An accidental `cdk destroy` or replacement leaves the logins in place.
      removalPolicy: RemovalPolicy.RETAIN,
    });

    const client = userPool.addClient('AndroidApp', {
      generateSecret: false,
      // adminUserPassword needs AWS credentials to use. Only the setup scripts use it.
      authFlows: { userSrp: true, adminUserPassword: true },
      disableOAuth: true,
      preventUserExistenceErrors: true,
      refreshTokenValidity: Duration.days(365),
    });

    const identityPool = new cognito.CfnIdentityPool(this, 'AppIdentities', {
      allowUnauthenticatedIdentities: false,
      allowClassicFlow: false,
      cognitoIdentityProviders: [
        {
          clientId: client.userPoolClientId,
          providerName: userPool.userPoolProviderName,
          serverSideTokenCheck: true,
        },
      ],
    });

    const readable = [
      ...FLOORS.flatMap((floor) => this.shadowArns(floor, FLOOR_SHADOWS)),
      ...this.shadowArns(HOUSEHOLD, [PHONES_SHADOW]),
    ];
    const writable = [
      ...FLOORS.flatMap((floor) => this.shadowArns(floor, ['settings'])),
      ...this.shadowArns(HOUSEHOLD, [PHONES_SHADOW]),
    ];

    const role = new iam.Role(this, 'AppRole', {
      description: 'Used by people signed in to the thermostat app',
      assumedBy: new iam.WebIdentityPrincipal('cognito-identity.amazonaws.com', {
        StringEquals: { 'cognito-identity.amazonaws.com:aud': identityPool.ref },
        'ForAnyValue:StringLike': { 'cognito-identity.amazonaws.com:amr': 'authenticated' },
      }),
      inlinePolicies: {
        Shadows: new iam.PolicyDocument({
          statements: [
            new iam.PolicyStatement({ actions: ['iot:GetThingShadow'], resources: readable }),
            new iam.PolicyStatement({ actions: ['iot:UpdateThingShadow'], resources: writable }),
          ],
        }),
      },
    });

    new cognito.CfnIdentityPoolRoleAttachment(this, 'AppIdentityRoles', {
      identityPoolId: identityPool.ref,
      roles: { authenticated: role.roleArn },
    });

    // AWS says signed-in Cognito users need this as well as the role above.
    // scripts/add-person.ts attaches it to each person.
    const iotPolicy = new iot.CfnPolicy(this, 'AppUserPolicy', {
      policyDocument: {
        Version: POLICY_VERSION,
        Statement: [
          { Effect: 'Allow', Action: 'iot:GetThingShadow', Resource: readable },
          { Effect: 'Allow', Action: 'iot:UpdateThingShadow', Resource: writable },
        ],
      },
    });

    return {
      userPoolId: userPool.userPoolId,
      userPoolClientId: client.userPoolClientId,
      identityPoolId: identityPool.ref,
      iotPolicyName: iotPolicy.ref,
    };
  }

  private notifications(endpoint: string) {
    const fn = new NodejsFunction(this, 'Notify', {
      description: 'Sends thermostat notifications to the phones',
      entry: fileURLToPath(new URL('../lambda/notify.ts', import.meta.url)),
      depsLockFilePath: fileURLToPath(new URL('../package-lock.json', import.meta.url)),
      runtime: lambda.Runtime.NODEJS_24_X,
      architecture: lambda.Architecture.ARM_64,
      memorySize: 256,
      timeout: Duration.seconds(30),
      // A failed run is tried twice more. After an hour the news is too old to be useful.
      retryAttempts: 2,
      maxEventAge: Duration.hours(1),
      environment: { IOT_ENDPOINT: endpoint },
      bundling: {
        format: OutputFormat.ESM,
        target: 'node24',
        minify: true,
        // google-auth-library contains CommonJS code that calls require().
        banner: "import { createRequire } from 'node:module';const require = createRequire(import.meta.url);",
      },
      logGroup: new logs.LogGroup(this, 'NotifyLogs', {
        retention: logs.RetentionDays.ONE_MONTH,
        removalPolicy: RemovalPolicy.DESTROY,
      }),
    });

    fn.addToRolePolicy(
      new iam.PolicyStatement({
        actions: ['iot:GetThingShadow'],
        resources: [
          ...FLOORS.flatMap((floor) => this.shadowArns(floor, ['settings', 'status'])),
          ...this.shadowArns(HOUSEHOLD, [PHONES_SHADOW, ALERTS_SHADOW]),
        ],
      }),
    );
    fn.addToRolePolicy(
      new iam.PolicyStatement({
        actions: ['iot:UpdateThingShadow'],
        resources: this.shadowArns(HOUSEHOLD, [PHONES_SHADOW, ALERTS_SHADOW]),
      }),
    );
    fn.addToRolePolicy(
      new iam.PolicyStatement({
        actions: ['ssm:GetParameter'],
        resources: [`arn:aws:ssm:${this.region}:${this.account}:parameter${FIREBASE_KEY_PARAMETER}`],
      }),
    );

    // "documents" messages hold the shadow before and after each update. A comparison with a
    // missing field is never true in IoT SQL, hence the defaults.
    const changed = (field: string, fallback: string) =>
      `get_or_default(current.state.reported.${field}, ${fallback}) <> ` +
      `get_or_default(previous.state.reported.${field}, ${fallback})`;
    const documents = (shadow: string) => `$aws/things/+/shadow/name/${shadow}/update/documents`;

    // Settings change a few times a day, so the function does the comparing.
    this.rule('SettingsChanged', fn, `SELECT *, 'settings' AS shadow, topic(3) AS thing FROM '${documents('settings')}'`);
    // Status changes every five minutes, so AWS IoT filters it before running the function.
    this.rule(
      'StatusChanged',
      fn,
      `SELECT *, 'status' AS shadow, topic(3) AS thing FROM '${documents('status')}' ` +
        `WHERE ${changed('cold', '0')} OR ${changed('error', "''")}`,
    );

    new events.Rule(this, 'HourlyCheck', {
      description: 'Looks for thermostats that have gone offline',
      schedule: events.Schedule.rate(Duration.hours(1)),
      targets: [new targets.LambdaFunction(fn, { event: events.RuleTargetInput.fromObject({ check: true }) })],
    });
  }

  private rule(id: string, fn: lambda.IFunction, sql: string) {
    const rule = new iot.CfnTopicRule(this, id, {
      topicRulePayload: {
        sql,
        awsIotSqlVersion: '2016-03-23',
        ruleDisabled: false,
        actions: [{ lambda: { functionArn: fn.functionArn } }],
      },
    });
    fn.addPermission(`${id}Permission`, {
      principal: new iam.ServicePrincipal('iot.amazonaws.com'),
      sourceArn: rule.attrArn,
      sourceAccount: Aws.ACCOUNT_ID,
    });
  }

  /** Optional, because the email address must not be in this public repository. */
  private billingAlert() {
    const email = new CfnParameter(this, 'AlertEmail', {
      type: 'String',
      default: '',
      description: 'Where to send the billing alert. Leave empty for no alert.',
    });
    const limit = new CfnParameter(this, 'MonthlyBudgetUsd', {
      type: 'Number',
      default: 5,
      minValue: 1,
      description: 'Alert when the whole AWS account passes this many US dollars in a month.',
    });
    const wanted = new CfnCondition(this, 'HasAlertEmail', {
      expression: Fn.conditionNot(Fn.conditionEquals(email.valueAsString, '')),
    });

    const budget = new budgets.CfnBudget(this, 'BillingAlert', {
      budget: {
        budgetType: 'COST',
        timeUnit: 'MONTHLY',
        budgetLimit: { amount: limit.valueAsNumber, unit: 'USD' },
      },
      notificationsWithSubscribers: (['ACTUAL', 'FORECASTED'] as const).map((notificationType) => ({
        notification: { notificationType, comparisonOperator: 'GREATER_THAN', threshold: 100 },
        subscribers: [{ subscriptionType: 'EMAIL', address: email.valueAsString }],
      })),
    });
    budget.cfnOptions.condition = wanted;
  }
}
