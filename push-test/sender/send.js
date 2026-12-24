// Sends one test message: node send.js <keys.json> <address.json> <name>
// The keys and the address stay out of this repository.
import { readFileSync } from 'node:fs';
import webpush from 'web-push';

const [keysFile, addressFile, name] = process.argv.slice(2);
const { publicKey, privateKey } = JSON.parse(readFileSync(keysFile, 'utf8'));
const address = JSON.parse(readFileSync(addressFile, 'utf8'));

const { statusCode } = await webpush
  .sendNotification(address, JSON.stringify({ name, sentAt: Date.now() }), {
    vapidDetails: { subject: 'https://example.com', publicKey, privateKey },
    urgency: 'high',
    TTL: 24 * 60 * 60,
    proxy: process.env.HTTPS_PROXY,
  })
  .catch((error) => {
    console.error(`Refused: ${error.statusCode} ${error.body ?? error.message}`);
    process.exit(1);
  });
console.log(`${new Date().toISOString()} ${name}: accepted (${statusCode})`);
