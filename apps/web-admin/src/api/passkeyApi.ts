import type { AuthResponse } from '@/types/api';
import { fetchWithAuth } from './apiClient';
import { apiRequest, unwrapResponse } from './http';

/** One Passkey saved on the account (GET /auth/passkey/list). */
export interface Passkey {
  id: string;
  credentialName: string | null;
  signatureCount: number;
  createdAt: string;
}

// WebAuthn speaks ArrayBuffers; the server (Yubico) speaks base64url JSON.
const fromB64url = (s: string) => {
  const b64 = s.replace(/-/g, '+').replace(/_/g, '/');
  const bin = atob(b64 + '='.repeat((4 - (b64.length % 4)) % 4));
  return Uint8Array.from(bin, (c) => c.charCodeAt(0)).buffer;
};
const toB64url = (buf: ArrayBuffer) =>
  btoa(String.fromCharCode(...new Uint8Array(buf)))
    .replace(/\+/g, '-')
    .replace(/\//g, '_')
    .replace(/=+$/, '');

type Descriptor = { id: string; type: string; transports?: string[] };
const toDescriptor = (d: Descriptor) =>
  ({
    ...d,
    id: fromB64url(d.id),
  }) as PublicKeyCredentialDescriptor;

/** The browser can make and use Passkeys here (needs a secure context: https or localhost). */
export const passkeysSupported = () =>
  typeof window !== 'undefined' && window.isSecureContext && 'PublicKeyCredential' in window;

/** The user closed the browser's Passkey prompt or it timed out: not an error worth a red line. */
export const passkeyCancelled = (e: unknown) =>
  e instanceof DOMException && (e.name === 'NotAllowedError' || e.name === 'AbortError');

export const listPasskeys = () => apiRequest<Passkey[]>('/auth/passkey/list');

export const deletePasskey = (id: string) =>
  apiRequest<null>(`/auth/passkey/${id}`, { method: 'DELETE' });

/** Adds a Passkey on this device: the password again (five-minute single-use proof), then the browser prompt. */
export const registerPasskey = async (password: string, name: string) => {
  const { proof } = await apiRequest<{ proof: string; expiresAt: string }>(
    '/auth/passkey/reauthenticate',
    { method: 'POST', body: { password } },
  );
  const options = await unwrapResponse<{ registrationId: string; optionsJson: string }>(
    await fetchWithAuth('/auth/passkey/register-options', {
      method: 'POST',
      headers: { 'X-Passkey-Reauth-Proof': proof },
    }),
  );
  const { publicKey } = JSON.parse(options.optionsJson);
  const created = (await navigator.credentials.create({
    publicKey: {
      ...publicKey,
      challenge: fromB64url(publicKey.challenge),
      user: { ...publicKey.user, id: fromB64url(publicKey.user.id) },
      excludeCredentials: (publicKey.excludeCredentials ?? []).map(toDescriptor),
      // A key the device keeps by itself, so signing in later needs no name typed first.
      authenticatorSelection: { ...publicKey.authenticatorSelection, residentKey: 'preferred' },
    },
  })) as PublicKeyCredential | null;
  if (!created) throw new DOMException('No credential', 'NotAllowedError');
  const response = created.response as AuthenticatorAttestationResponse;
  const credentialJson = JSON.stringify({
    type: created.type,
    id: created.id,
    rawId: toB64url(created.rawId),
    response: {
      attestationObject: toB64url(response.attestationObject),
      clientDataJSON: toB64url(response.clientDataJSON),
      transports: response.getTransports?.() ?? [],
    },
    clientExtensionResults: created.getClientExtensionResults(),
  });
  return apiRequest('/auth/passkey/register-verify', {
    method: 'POST',
    body: { registrationId: options.registrationId, credentialJson, credentialName: name },
  });
};

/** Signs in with a Passkey; the name narrows the prompt to that account's keys when given. */
export const loginWithPasskey = async (usernameOrEmail?: string, remember = true) => {
  const options = await apiRequest<{ assertionId: string; optionsJson: string }>(
    '/auth/passkey/login-options',
    {
      method: 'POST',
      body: usernameOrEmail ? { usernameOrEmail } : {},
      anonymous: true,
    },
  );
  const { publicKey } = JSON.parse(options.optionsJson);
  const got = (await navigator.credentials.get({
    publicKey: {
      ...publicKey,
      challenge: fromB64url(publicKey.challenge),
      allowCredentials: (publicKey.allowCredentials ?? []).map(toDescriptor),
    },
  })) as PublicKeyCredential | null;
  if (!got) throw new DOMException('No credential', 'NotAllowedError');
  const response = got.response as AuthenticatorAssertionResponse;
  const credentialJson = JSON.stringify({
    type: got.type,
    id: got.id,
    rawId: toB64url(got.rawId),
    response: {
      authenticatorData: toB64url(response.authenticatorData),
      clientDataJSON: toB64url(response.clientDataJSON),
      signature: toB64url(response.signature),
      userHandle: response.userHandle ? toB64url(response.userHandle) : null,
    },
    clientExtensionResults: got.getClientExtensionResults(),
  });
  return apiRequest<AuthResponse>('/auth/passkey/login-verify', {
    method: 'POST',
    body: { assertionId: options.assertionId, credentialJson },
    anonymous: true,
    cookieSession: true,
    remember,
  });
};
