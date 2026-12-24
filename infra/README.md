# AWS infrastructure

AWS CDK code for the link between the thermostats and the Android app, following the
[design](../docs/aws-link-design.md). It is set up for the London region (`eu-west-2`).

**It has never been deployed.** GitHub can deploy it, but only when someone starts it by hand.
The tests check the generated template and the function's logic, not a live AWS account.

## What it creates

| Part | Purpose |
|---|---|
| IoT things `upstairs`, `downstairs`, `household` | Hold the shadows. Thermostats and the app create the shadows on first use. |
| IoT policy for thermostats | Each thermostat can reach its own three shadows only. |
| Cognito user pool, app client and identity pool | Sign-in for the app. There is no public sign-up and no guest access. |
| Role and IoT policy for the app | Read all six thermostat shadows. Change only the two `settings` shadows and the list of phones. |
| `Notify` function, two IoT rules and an hourly timer | Override, cold and fault notifications. |
| Billing alert | Optional. An email if the AWS account passes a monthly limit. |

## Check it

Needs Node.js 22 or later. No AWS account is needed.

```sh
cd infra
npm ci
npm run check   # types
npm test
npm run synth   # writes the CloudFormation template to cdk.out/
```

## Deploy it from GitHub

### Set up once

1. Sign in to the [AWS console](https://eu-west-2.console.aws.amazon.com/cloudshell/home?region=eu-west-2)
   as an administrator, open CloudShell in the London region and run:

   ```sh
   git clone https://github.com/andymantell/drayton-thermostat-esp32 /tmp/thermostat
   /tmp/thermostat/infra/github/setup-aws.sh
   ```

   This prepares the account for CDK and creates a role that only the `main` branch of this
   repository can use. It prints the role's name (ARN). It doesn't deploy the thermostat stack.

2. In GitHub, under
   [Settings > Secrets and variables > Actions](https://github.com/andymantell/drayton-thermostat-esp32/settings/secrets/actions),
   add these repository secrets:

   | Secret | Value |
   |---|---|
   | `AWS_ROLE_ARN` | The ARN that the script printed |
   | `ALERT_EMAIL` | Optional. Where to send the [billing alert](#billing-alert) |

No AWS key is stored in GitHub. Each run signs in with a token that lasts an hour. The ARN isn't
a password, but it contains the account number, and a secret keeps that out of the public logs.

The role can deploy anything CDK can, which by default is anything in the account. So anyone who
can push to `main` can change the AWS account.

### Each time

Open [the AWS workflow](https://github.com/andymantell/drayton-thermostat-esp32/actions/workflows/infra.yml),
press **Run workflow** and choose:

- **preview** to see what would change, without changing it
- **deploy** to change it

Merging to `main` only runs the checks. The logs are public, so they leave out the stack's
outputs. Those are in the AWS console under CloudFormation > Thermostat > Outputs.

### Billing alert

The alert covers the **whole AWS account**, not only this project, and defaults to $5 a month.
AWS emails a link that must be clicked before alerts are sent. Later deployments remember the
address, even if the secret is removed.

## Deploy it from a computer

This needs AWS credentials on the computer, and an account prepared with `setup-aws.sh` or
`npx cdk bootstrap`.

```sh
npx cdk diff
npx cdk deploy --parameters AlertEmail=you@example.com --outputs-file outputs.json
```

Leave out `--parameters` for no billing alert. Add `--parameters MonthlyBudgetUsd=20` to change
the limit.

## After the first deployment

These print passwords or handle private keys, so they aren't in the GitHub workflow. Run them
in CloudShell or on a computer, in `infra/` after `npm ci`.

1. Create a login for each person. This prints a password, once:

   ```sh
   npm run add-person -- someone@example.com
   ```

   Running it again for the same person gives them a new password.
   `npm run remove-person -- someone@example.com` deletes the login and its phones.

2. Make the key pair that signs notifications. Until then everything else works and the
   function logs what it would have sent.

   ```sh
   npm run setup-push
   ```

   The private key goes straight into AWS, encrypted, and is never shown. The public key is
   printed, for the app. Running it again prints the same public key. `--replace` makes a new
   pair, and then phones get no notifications until the app has the new public key.

3. Create each thermostat's certificate:

   ```sh
   npm run setup-thermostat -- upstairs
   ```

   The key and certificate go in `secrets/upstairs/`. Loading them onto the thermostat needs
   firmware that doesn't exist yet. `--replace` makes a new certificate and deactivates the
   old one, for a lost or replaced thermostat.

**This repository is public.** `outputs.json` and `secrets/` are in `.gitignore`. Never commit
them.

`npx cdk destroy` removes the stack, except for the user pool, which is kept so that logins
aren't lost by accident. AWS refuses to delete an IoT policy while a certificate or a person
still has it, so remove those first.

## Values for the app

The stack's outputs contain these. They identify the account but give no access
by themselves. Keep them out of the repository all the same.

| Output | Use |
|---|---|
| `Region` | AWS region |
| `IotEndpoint` | Host name for shadow requests |
| `UserPoolId`, `UserPoolClientId` | Signing in with email and password (SRP). The client has no secret. |
| `IdentityPoolId` | Swapping the sign-in for temporary AWS credentials (enhanced flow) |

The app also needs the public key that `npm run setup-push` prints.

Shadow requests are signed with SigV4, service name `iotdata`:

```
GET  https://{IotEndpoint}/things/upstairs/shadow?name=settings
POST https://{IotEndpoint}/things/upstairs/shadow?name=settings
```

### Registering a phone

The app gets a web push address from Google Play services through
[UnifiedPush](https://unifiedpush.org/kdoc/embedded_fcm_distributor/), using only the public key.
No Firebase project is involved. It writes the address to `phones` on `household`, under a random
ID that it makes once and keeps. The Cognito identity ID is there so that `remove-person` can find
the phone:

```json
{
  "state": {
    "reported": {
      "phones": {
        "RANDOM_ID": {
          "identityId": "eu-west-2:...",
          "endpoint": "https://fcm.googleapis.com/fcm/send/...",
          "p256dh": "...",
          "auth": "..."
        }
      }
    }
  }
}
```

- `p256dh` and `auth` are the phone's public key and shared secret, in unpadded base64url. The
  function uses them to encrypt messages, so that only the phone can read them.
- The app should write this whenever its address changes and each time it starts, because the
  function removes a phone by itself when Google says the address is gone.
- Setting an ID to `null` removes that phone, for example on signing out.
- The function ignores addresses that aren't at `https://fcm.googleapis.com/`.

### Notification messages

Each message is a JSON object, encrypted as web push (`aes128gcm`), and the app builds the
notification. Every value is a string. Temperatures are tenths of a degree and times are UTC epoch seconds.

| `type` | Other fields |
|---|---|
| `override` | `target`, `until`, `setAt`, `by` (`app` or `device`) |
| `override_cleared` | `setAt` |
| `cold` | `temp`, which may be empty |
| `cold_cleared` | |
| `fault` | `fault` (`sensor` or `offline`), `heating`, and `since` if offline |
| `fault_cleared` | `fault` |

- All have `floor` (`upstairs` or `downstairs`) and `at`, when the message was made.
- `heating` is `on`, `off`, or `off_unconfirmed` if it was switched off but the thermostat
  hasn't confirmed.
- Messages can arrive twice or out of order. For overrides, ignore a `setAt` older than the
  last one seen for that floor. For the rest, compare `at`.

## What the thermostat must report

The function relies on these details, which add to the design:

- `error` in `status` is a comma-separated list of codes, or empty. `sensor` means the
  temperature sensor failed, and is the only one that sends a notification. `settings` means
  the settings from AWS were invalid.
- `uptime` is in every status update, because its timestamp in AWS is "last seen".
- A cancelled override keeps its `override` object, with `until` set to 0 and a new `setAt`.

## To check on the first deployment

- That a notification sent by the function reaches a phone.
- That the app can read and write shadows with the permissions here.
- That a thermostat can connect and reach its shadows, and is refused the other floor's.
- That the status rule runs the function when `cold` or `error` changes, and not otherwise.
