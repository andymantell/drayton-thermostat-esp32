/** Sends one message to one phone through Firebase Cloud Messaging's HTTP v1 API. */
import { JWT } from 'google-auth-library';
import type { Message } from './messages.ts';

export interface ServiceAccount {
  project_id: string;
  client_email: string;
  private_key: string;
}

/** `gone` means the app was uninstalled or re-registered, so the phone should be forgotten. */
export type Outcome = 'sent' | 'gone' | 'failed';

export function accessTokens(account: ServiceAccount): () => Promise<string> {
  const jwt = new JWT({
    email: account.client_email,
    key: account.private_key,
    scopes: ['https://www.googleapis.com/auth/firebase.messaging'],
  });
  return async () => {
    const { token } = await jwt.getAccessToken();
    if (!token) throw new Error('Google returned no access token');
    return token;
  };
}

export async function sendToPhone(
  projectId: string,
  token: string,
  fid: string,
  message: Message,
  retryDelayMs = 1000,
): Promise<Outcome> {
  const body = JSON.stringify({
    message: {
      fid,
      data: message.data,
      android: { priority: message.urgent ? 'HIGH' : 'NORMAL', ttl: `${message.ttlSeconds}s` },
    },
  });

  for (let attempt = 1; ; attempt++) {
    let problem: string;
    let temporary = true;
    try {
      const response = await fetch(`https://fcm.googleapis.com/v1/projects/${projectId}/messages:send`, {
        method: 'POST',
        headers: { authorization: `Bearer ${token}`, 'content-type': 'application/json' },
        body,
        signal: AbortSignal.timeout(8000),
      });
      if (response.ok) return 'sent';
      const text = await response.text();
      // A 404 can also mean a wrong project, which is no reason to forget a phone.
      if (response.status === 404 && text.includes('UNREGISTERED')) return 'gone';
      problem = `${response.status} ${text}`;
      temporary = response.status === 429 || response.status >= 500;
    } catch (error) {
      problem = String(error);
    }
    if (!temporary || attempt === 2) {
      console.error(`FCM refused a message: ${problem}`);
      return 'failed';
    }
    await new Promise((resolve) => setTimeout(resolve, retryDelayMs));
  }
}
