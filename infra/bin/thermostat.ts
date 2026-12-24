import { App } from 'aws-cdk-lib';
import { REGION, STACK_NAME } from '../lib/names.ts';
import { ThermostatStack } from '../lib/thermostat-stack.ts';

const app = new App();

// The account comes from whoever runs the deployment, so it is never written here.
new ThermostatStack(app, STACK_NAME, {
  env: { region: REGION },
  description: 'Links the thermostats and the Android app. See infra/README.md.',
});
