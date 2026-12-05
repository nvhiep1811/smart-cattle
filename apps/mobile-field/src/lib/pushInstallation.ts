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

const depsQueues = new WeakMap<Deps, Promise<void>>();

/** Serializes installation reads/writes per deps instance so concurrent triggers cannot race into 409s. */
function runExclusive<T>(deps: Deps, task: () => Promise<T>): Promise<T> {
  const previous = depsQueues.get(deps) ?? Promise.resolve();
  const result = previous.then(task, task);
  const tail = result.then(
    () => undefined,
    () => undefined,
  );
  depsQueues.set(deps, tail);
  return result;
}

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

async function ensureRegisteredUnlocked(device: Device, deps: Deps): Promise<Saved> {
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

/**
 * Registers (or refreshes, or rebinds to the signed-in account) this phone. A refused change (409: the last response
 * was lost, or the generation moved on) is recovered by rotating the secret when the account still owns it; one that
 * cannot be recovered starts a new installation. Anything else (push off: 503, offline) leaves the phone as it was.
 */
export function ensureRegistered(device: Device, deps: Deps): Promise<Saved> {
  return runExclusive(deps, () => ensureRegisteredUnlocked(device, deps));
}

async function revokeInstallationUnlocked(deps: Deps): Promise<void> {
  const saved = await deps.load();
  if (!saved?.secret || saved.generation < 1) return;
  const done = await deps.revoke(saved.id, {
    expectedGeneration: saved.generation,
    installationSecret: saved.secret,
  });
  await deps.save({ ...saved, generation: done.generation });
}

/** Signing out: the server stops pushing to this phone; the secret stays for the next sign-in to rebind with. */
export function revokeInstallation(deps: Deps): Promise<void> {
  return runExclusive(deps, () => revokeInstallationUnlocked(deps));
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

export interface PushRegistrationTarget {
  userId?: string;
  farmId: string;
  device: Device;
}

export interface SyncState {
  signature: string;
  farmIds: string[];
}

export interface SyncDeps<TPrefs extends Preferences = Preferences> {
  installation: Deps;
  loadSyncState: () => Promise<SyncState | null>;
  saveSyncState: (state: SyncState | null) => Promise<void>;
  getPreferences: (farmId: string) => Promise<TPrefs>;
  savePreferences: (farmId: string, prefs: TPrefs) => Promise<unknown>;
}

/** Builds a deterministic fingerprint for the active account + device installation state. */
export function registrationSignature(device: Device, userId?: string): string {
  return [
    userId ?? '',
    device.projectId,
    device.environment,
    device.platform,
    device.locale,
    device.pushToken,
  ].join('|');
}

/**
 * Synchronizes this phone's push installation and farm PUSH channel preference once per unchanged state,
 * skipping redundant PUT /notification-installations and preference calls across app restarts or overlapping events.
 */
export async function syncPushRegistration<TPrefs extends Preferences>(
  target: PushRegistrationTarget,
  deps: SyncDeps<TPrefs>,
): Promise<void> {
  await runExclusive(deps.installation, async () => {
    const [saved, state] = await Promise.all([deps.installation.load(), deps.loadSyncState()]);
    const signature = registrationSignature(target.device, target.userId);
    const hasActiveSaved = Boolean(saved?.secret && saved.generation >= 1);
    const unchanged = hasActiveSaved && state?.signature === signature;

    let farmIds = unchanged && state ? state.farmIds : [];

    if (!unchanged) {
      await ensureRegisteredUnlocked(target.device, deps.installation);
      farmIds = [];
      await deps.saveSyncState({ signature, farmIds });
    }

    if (!farmIds.includes(target.farmId)) {
      const next = withPush(await deps.getPreferences(target.farmId));
      if (next) await deps.savePreferences(target.farmId, next);
      await deps.saveSyncState({ signature, farmIds: [...farmIds, target.farmId] });
    }
  });
}

/** Revokes the active installation on sign-out and clears cached sync state so the next sign-in rebinds cleanly. */
export async function revokeSyncedRegistration<TPrefs extends Preferences>(
  deps: SyncDeps<TPrefs>,
): Promise<void> {
  await runExclusive(deps.installation, async () => {
    try {
      await revokeInstallationUnlocked(deps.installation);
    } finally {
      await deps.saveSyncState(null);
    }
  });
}

/**
 * Clears cached sync state on remote session revocation or fresh login so the next sync rebinds
 * the active installation secret to the new server login generation.
 */
export async function clearSyncedRegistrationState<TPrefs extends Preferences>(
  deps: Pick<SyncDeps<TPrefs>, 'installation' | 'saveSyncState'>,
): Promise<void> {
  await runExclusive(deps.installation, async () => {
    await deps.saveSyncState(null);
  });
}

export interface DevicePushTokenPayload {
  type: string;
  data: unknown;
}

export interface PushTokenTracker {
  beginInitialFetch: () => void;
  endInitialFetch: () => void;
  markInitialToken: (token: DevicePushTokenPayload) => void;
  shouldHandleListenerToken: (token: DevicePushTokenPayload) => boolean;
  /** Call when handling a listener token failed, so the next event for the same token is handled again. */
  releaseListenerToken: (token: DevicePushTokenPayload) => void;
}

/** Normalizes a native DevicePushToken payload into a stable comparison key without holding raw token types. */
export function serializeDevicePushToken(token: DevicePushTokenPayload): string {
  if (typeof token.data === 'string') return `${token.type}:${token.data}`;
  try {
    return `${token.type}:${JSON.stringify(token.data) ?? ''}`;
  } catch {
    return `${token.type}:${String(token.data)}`;
  }
}

/**
 * Coordinates initial native token fetch and addPushTokenListener callbacks so native emissions caused by
 * getDevicePushTokenAsync() or repeated identical tokens never trigger redundant or recursive Expo token lookups.
 */
export function createPushTokenTracker(): PushTokenTracker {
  let initialInFlight = false;
  let lastKey: string | null = null;

  return {
    beginInitialFetch: () => {
      initialInFlight = true;
    },
    endInitialFetch: () => {
      initialInFlight = false;
    },
    markInitialToken: (token: DevicePushTokenPayload) => {
      initialInFlight = false;
      lastKey = serializeDevicePushToken(token);
    },
    shouldHandleListenerToken: (token: DevicePushTokenPayload) => {
      const key = serializeDevicePushToken(token);
      if (initialInFlight || key === lastKey) return false;
      lastKey = key;
      return true;
    },
    releaseListenerToken: (token: DevicePushTokenPayload) => {
      if (lastKey === serializeDevicePushToken(token)) lastKey = null;
    },
  };
}
