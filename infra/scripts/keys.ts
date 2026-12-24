import 'reflect-metadata'; // @peculiar/x509 needs this loaded first.
import { webcrypto } from 'node:crypto';
import * as x509 from '@peculiar/x509';

/** Makes a private key and the request for a certificate that matches it, both as PEM text. */
export async function createKeyAndRequest(name: string): Promise<{ privateKey: string; request: string }> {
  x509.cryptoProvider.set(webcrypto as Crypto);
  const algorithm = { name: 'ECDSA', namedCurve: 'P-256', hash: 'SHA-256' };
  const keys = await webcrypto.subtle.generateKey(algorithm, true, ['sign', 'verify']);
  const request = await x509.Pkcs10CertificateRequestGenerator.create({
    name: `CN=${name}`,
    keys: keys as CryptoKeyPair,
    signingAlgorithm: algorithm,
  });
  const exported = await webcrypto.subtle.exportKey('pkcs8', keys.privateKey);
  return {
    privateKey: `${x509.PemConverter.encode(exported, 'PRIVATE KEY')}\n`,
    request: request.toString('pem'),
  };
}
