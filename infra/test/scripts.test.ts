import { createPrivateKey, createPublicKey } from 'node:crypto';
import { expect, test } from 'vitest';
import { randomPassword } from '../scripts/common.ts';
import { createKeyAndRequest } from '../scripts/keys.ts';
import * as x509 from '@peculiar/x509';

test('passwords meet the rules of the user pool', () => {
  for (let i = 0; i < 200; i++) {
    const password = randomPassword();
    expect(password).toHaveLength(18);
    for (const set of [/[a-z]/, /[A-Z]/, /[0-9]/, /[-_!]/]) expect(password).toMatch(set);
  }
});

test('the certificate request is signed by its private key', async () => {
  const { privateKey, request } = await createKeyAndRequest('upstairs');
  const parsed = new x509.Pkcs10CertificateRequest(request);
  expect(parsed.subject).toBe('CN=upstairs');
  expect(await parsed.verify()).toBe(true);
  const fromKey = createPublicKey(createPrivateKey(privateKey)).export({ type: 'spki', format: 'der' });
  expect(Buffer.from(parsed.publicKey.rawData).equals(fromKey)).toBe(true);
});
