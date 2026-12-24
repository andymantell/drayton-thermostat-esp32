/**
 * Sends one message to one phone with web push. Google delivers it, but no Firebase project is
 * needed: messages are signed with our own key pair and encrypted so that only the phone can
 * read them.
 */
import { generateRequestDetails } from 'web-push';
import type { Message } from './messages.ts';

/** The VAPID key pair made by scripts/setup-push.ts. */
export interface PushKeys {
  publicKey: string;
  privateKey: string;
}

/** Where a phone's messages go. The app gets this from Google Play services. */
export interface Address {
  endpoint: string;
  p256dh: string;
  auth: string;
}

/** `gone` means the app was uninstalled or re-registered, so the phone should be forgotten. */
export type Outcome = 'sent' | 'gone' | 'failed';

/** The only service the app registers with. Nothing else is ever contacted. */
const GOOGLE = 'https://fcm.googleapis.com/';

export function isAddress(value: unknown): value is Address {
  const { endpoint, p256dh, auth } = (value ?? {}) as Partial<Address>;
  return (
    typeof endpoint === 'string' &&
    endpoint.startsWith(GOOGLE) &&
    typeof p256dh === 'string' &&
    typeof auth === 'string'
  );
}

export async function sendToPhone(
  keys: PushKeys,
  address: Address,
  message: Message,
  retryDelayMs = 1000,
): Promise<Outcome> {
  let request;
  try {
    request = generateRequestDetails(
      { endpoint: address.endpoint, keys: { p256dh: address.p256dh, auth: address.auth } },
      JSON.stringify(message.data),
      {
        // The standard asks for a contact, but Google doesn't check it. This is a placeholder
        // because the repository is public.
        vapidDetails: { subject: 'https://example.com', ...keys },
        TTL: message.ttlSeconds,
        urgency: message.urgent ? 'high' : 'normal',
      },
    );
  } catch (error) {
    // One phone with a damaged address mustn't stop the other from being told.
    console.error(`Could not encrypt a message: ${error instanceof Error ? error.message : 'unknown error'}`);
    return 'failed';
  }

  for (let attempt = 1; ; attempt++) {
    let problem: string;
    let temporary = true;
    try {
      const response = await fetch(request.endpoint, {
        method: 'POST',
        headers: request.headers as Record<string, string>,
        body: new Uint8Array(request.body!),
        signal: AbortSignal.timeout(8000),
      });
      if (response.ok) return 'sent';
      if (response.status === 404 || response.status === 410) return 'gone';
      problem = `${response.status} ${await response.text()}`;
      temporary = response.status === 429 || response.status >= 500;
    } catch (error) {
      problem = String(error);
    }
    if (!temporary || attempt === 2) {
      console.error(`Google refused a message: ${problem}`);
      return 'failed';
    }
    await new Promise((resolve) => setTimeout(resolve, retryDelayMs));
  }
}
