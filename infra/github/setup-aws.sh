#!/usr/bin/env bash
# Run once, in AWS CloudShell or anywhere signed in to the AWS account as an administrator.
# Prepares the account for CDK and lets GitHub Actions deploy from main. Safe to run again.
# It does not deploy the thermostat stack.
set -euo pipefail
cd "$(dirname "$0")"

export AWS_REGION=eu-west-2 AWS_DEFAULT_REGION=eu-west-2
access_stack=thermostat-github-access

stack_exists() {
  local error
  if error=$(aws cloudformation describe-stacks --stack-name "$1" 2>&1 >/dev/null); then
    return 0
  elif [[ $error == *'does not exist'* ]]; then
    return 1
  fi
  echo "$error" >&2
  exit 1
}

account=$(aws sts get-caller-identity --query Account --output text)

if stack_exists CDKToolkit; then
  echo 'The account is already prepared for CDK.'
else
  # Outside the repository, so that the CLI doesn't look for the app and its packages.
  (cd / && npx --yes aws-cdk@2.1152.0 bootstrap "aws://$account/$AWS_REGION")
fi

# On a second run, leave the first run's choice alone.
parameters=()
if ! stack_exists "$access_stack"; then
  providers=$(aws iam list-open-id-connect-providers --query 'OpenIDConnectProviderList[].Arn' --output text)
  if [[ $providers == *oidc-provider/token.actions.githubusercontent.com* ]]; then
    parameters=(--parameter-overrides CreateProvider=false)
  fi
fi

aws cloudformation deploy \
  --stack-name "$access_stack" \
  --template-file aws-access.yaml \
  --capabilities CAPABILITY_IAM \
  --no-fail-on-empty-changeset \
  "${parameters[@]}"

echo
echo 'Add this in GitHub as a repository secret called AWS_ROLE_ARN:'
aws cloudformation describe-stacks --stack-name "$access_stack" \
  --query "Stacks[0].Outputs[?OutputKey=='RoleArn'].OutputValue" --output text
