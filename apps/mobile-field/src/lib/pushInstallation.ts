// This phone as a push installation (contract: docs/api/openapi-notification-delivery-v1.yaml). The phone keeps a
// random id, the generation and the secret the server last rotated; every change sends them back, so a token alone
// never claims another phone. Kept free of React Native so it can be tested as plain code.

export interface Saved {
  id: string;
  generation: number;
  secret: string | null;
}

export interface Device {
  projectId: string;
  environment: string;
  platform: 'IOS' | 'ANDROID';
  locale: 'vi' | 'en';
  pushToken: string;
}

interface Registered {
  id: string;
  generation: number;
  installationSecret: string;
}

export interface Deps {
  load: () => Promise<Saved | null>;
  save: (saved: Saved) => Promise<void>;
  newId: () => string;
  register: (
    id: string,
    body: Device & { expectedGeneration: number; installationSecret?: string },
  ) => Promise<Registered>;
  read: (id: string) => Promise<{ generation: number }>;
  rotate: (id: string, expectedGeneration: number) => Promise<Registered>;
  revoke: (
    id: string,
    body: { expectedGeneration: number; installationSecret: string },
  ) => Promise<{ generation: number }>;
}

const statusOf = (e: unknown) => (e as { status?: number } | null)?.status;

async function put(device: Device, saved: Saved, deps: Deps) {
  const done = await deps.register(saved.id, {
    ...device,
    expectedGeneration: saved.generation,
    ...(saved.secret ? { installationSecret: saved.secret } : {}),
  });
  const next = { id: done.id, generation: done.generation, secret: done.installationSecret };
  await deps.save(next);
  return next;
}

/**
 * Registers (or refreshes, or rebinds to the signed-in account) this phone. A refused change (409: the last response
 * was lost, or the generation moved on) is recovered by rotating the secret when the account still owns it; one that
 * cannot be recovered starts a new installation. Anything else (push off: 503, offline) leaves the phone as it was.
 */
export async function ensureRegistered(device: Device, deps: Deps): Promise<Saved> {
  const saved = (await deps.load()) ?? { id: deps.newId(), generation: 0, secret: null };
  try {
    return await put(device, saved, deps);
  } catch (e) {
    if (statusOf(e) !== 409) throw e;
  }
  try {
    const current = await deps.read(saved.id);
    const rotated = await deps.rotate(saved.id, current.generation);
    const recovered = {
      id: saved.id,
      generation: rotated.generation,
      secret: rotated.installationSecret,
    };
    await deps.save(recovered);
    return await put(device, recovered, deps);
  } catch (e) {
    const status = statusOf(e);
    if (status !== 404 && status !== 409) throw e;
  }
  return put(device, { id: deps.newId(), generation: 0, secret: null }, deps);
}

/** Signing out: the server stops pushing to this phone; the secret stays for the next sign-in to rebind with. */
export async function revokeInstallation(deps: Deps): Promise<void> {
  const saved = await deps.load();
  if (!saved?.secret || saved.generation < 1) return;
  const done = await deps.revoke(saved.id, {
    expectedGeneration: saved.generation,
    installationSecret: saved.secret,
  });
  await deps.save({ ...saved, generation: done.generation });
}

/** The member's notification choices (GET/PUT /notifications/preferences); only the channels are touched here. */
export interface Preferences {
  channels: string[];
}

/**
 * Allowing notifications on the phone is the worker's yes to push: the choices with PUSH added, or null when push is
 * already on. Types, quiet hours and the time zone stay as the person set them.
 */
export function withPush<T extends Preferences>(prefs: T): T | null {
  return prefs.channels.includes('PUSH')
    ? null
    : { ...prefs, channels: [...prefs.channels, 'PUSH'] };
}
