import { createDecipheriv, createECDH, hkdfSync, randomBytes } from 'node:crypto';

/** A phone that decrypts messages by the web push standards (RFC 8188 and RFC 8291). */
export class FakePhone {
  private readonly keys = createECDH('prime256v1');
  private readonly auth = randomBytes(16);
  readonly registration: { identityId: string; endpoint: string; p256dh: string; auth: string };

  constructor(readonly name: string) {
    this.registration = {
      identityId: `eu-west-2:${name}`,
      endpoint: `https://fcm.googleapis.com/fcm/send/${name}`,
      p256dh: this.keys.generateKeys('base64url'),
      auth: this.auth.toString('base64url'),
    };
  }

  decrypt(body: Uint8Array): string {
    const message = Buffer.from(body);
    const salt = message.subarray(0, 16);
    const keyLength = message[20]!;
    const sender = message.subarray(21, 21 + keyLength);
    const sealed = message.subarray(21 + keyLength);

    const derive = (secret: Uint8Array, salt: Uint8Array, info: string | Uint8Array, length: number) =>
      Buffer.from(hkdfSync('sha256', secret, salt, info, length));
    const context = Buffer.concat([Buffer.from('WebPush: info\0'), this.keys.getPublicKey(), sender]);
    const secret = derive(this.keys.computeSecret(sender), this.auth, context, 32);
    const key = derive(secret, salt, 'Content-Encoding: aes128gcm\0', 16);
    const nonce = derive(secret, salt, 'Content-Encoding: nonce\0', 12);

    const decipher = createDecipheriv('aes-128-gcm', key, nonce);
    decipher.setAuthTag(sealed.subarray(-16));
    const padded = Buffer.concat([decipher.update(sealed.subarray(0, -16)), decipher.final()]);
    return padded.subarray(0, padded.lastIndexOf(2)).toString();
  }
}
