import type { KeyValueStorage } from '../storage/types';

/**
 * Work done with no signal waits here, in the order it was done, and goes to the server once the phone is back
 * online. Every item keeps the Idempotency-Key it was first sent with: a send whose answer was lost, sent again, is
 * applied once by the server (it replays its receipt), so nothing is ever written twice.
 */

export type OutboxKind =
  | 'health-report'
  | 'task-progress'
  | 'task-start'
  | 'step-photo'
  | 'cow-photo'
  | 'step-evidence'
  | 'cow-record'
  | 'hand-in'
  | 'field-request';

export type OutboxPhotoPayload = {
  /** Durable local file URI inside Paths.document/evidence/<taskId>/... */
  localUri: string;
  /** 0-based evidence step index on the task spec. */
  step: number;
  width: number;
  height: number;
  /** Original ISO timestamp when the worker tapped shutter. */
  takenAt: string;
  /** Already uploaded, not yet safe to bind. */
  scanId?: string;
  /** Checkpointed once upload+scan completes so a retry after network drop only binds. */
  attachmentId?: string;
};

export type OutboxCowPhotoPayload = {
  cattleId: string;
  /** Durable local file copies inside Paths.document/evidence/<taskId>/... */
  photos: {
    localUri: string;
    width: number;
    height: number;
    scanId?: string;
    attachmentId?: string;
  }[];
};

export type OutboxRequest = {
  method: 'POST' | 'PATCH' | 'PUT';
  path: string;
  body: unknown;
};

export type OutboxItem = {
  /** The Idempotency-Key, the same on every send. */
  id: string;
  farmId: string;
  kind: OutboxKind;
  /** What the worker did, as the waiting list shows it ("Kiểm tra đàn · SC-27003"). */
  label: string;
  request: OutboxRequest;
  /** Present on `step-photo` items: local file + original capture time + optional uploaded attachmentId. */
  photo?: OutboxPhotoPayload;
  /** Present on `cow-photo` items: cow id + durable local photo copies with per-file attachmentId checkpoints. */
  cowPhoto?: OutboxCowPhotoPayload;
  observation?: {
    weightKg: number | null;
    readings?: { observedAt: string; proof: boolean };
    receipt?: { kind: 'late' | 'normal'; id: string };
  };
  /** The work it belongs to, to refresh its screens once sent. */
  taskId?: string;
  /** Who did it, in which farm ("account:farm"): sent only under that person's own session in that farm. */
  owner?: string;
  createdAt: string;
  attempts: number;
  /** waiting: sent when online; failed: the server refused it (shown, never sent again on its own). */
  state: 'waiting' | 'failed';
  issue?: OutboxIssue;
  previous?: Pick<OutboxItem, 'id' | 'request' | 'createdAt'>[];
  error?: string;
  retake?: 'PHOTO_REJECTED' | 'LOCAL_FILE_MISSING';
};

export type FlushResult = { sent: number; failed: number; offline: boolean };

// A replay can omit server checkpoints added since enqueue, but cannot replace them.
function samePhoto(
  stored?: OutboxCowPhotoPayload['photos'][number],
  incoming?: OutboxCowPhotoPayload['photos'][number],
) {
  if (!stored || !incoming) return stored === incoming;
  return (
    stored.localUri === incoming.localUri &&
    stored.width === incoming.width &&
    stored.height === incoming.height &&
    (incoming.scanId === undefined || incoming.scanId === stored.scanId) &&
    (incoming.attachmentId === undefined || incoming.attachmentId === stored.attachmentId)
  );
}

/** No answer at all (no signal, server unreachable) or a busy server: try again later, unchanged. */
export const isRetryable = (e: unknown) => {
  const status = (e as { status?: unknown } | null)?.status;
  return (
    typeof status !== 'number' || status === 0 || status === 408 || status === 429 || status >= 500
  );
};

/** No response: the server may already have committed. */
export const isOffline = (e: unknown) => (e as { status?: unknown } | null)?.status === 0;

const STORAGE_KEY = 'smartcattle_outbox_v1';

export type OutboxIssue =
  'version' | 'conflict' | 'access' | 'key' | 'dependency' | 'uncertain' | 'busy' | 'preview';

export class OutboxStorageError extends Error {
  constructor() {
    super('OUTBOX_STORAGE_ERROR');
  }
}

export function classifyIssue(
  error: unknown,
  item: Pick<OutboxItem, 'taskId' | 'request' | 'kind'>,
): OutboxIssue | undefined {
  const { status, code, serverMessage } = (error ?? {}) as {
    status?: number;
    code?: string;
    serverMessage?: string;
  };
  if (
    item.kind === 'health-report' &&
    item.request.path === '/work-tasks/readings' &&
    ((status === 403 && serverMessage === 'Diagnosis preview is not accessible') ||
      (status === 409 && serverMessage === 'Diagnosis preview has expired'))
  )
    return 'preview';
  if (status === 401 || status === 403 || status === 404) return 'access';
  if (status === 429) return 'busy';
  if (status === 0 || status === 408 || (status && status >= 500)) return 'uncertain';
  if (status !== 409) return;
  if (serverMessage === 'Idempotency key was used with a different request') return 'key';
  if (
    item.taskId &&
    code === 'CONFLICT' &&
    serverMessage === 'Work task version conflict' &&
    (item.kind === 'task-progress' || item.kind === 'task-start' || item.kind === 'hand-in') &&
    Number.isSafeInteger((item.request.body as { expectedVersion?: unknown })?.expectedVersion)
  )
    return 'version';
  return 'conflict';
}

function decode(raw: string | null): OutboxItem[] {
  if (raw === null) return [];
  const data = JSON.parse(raw);
  if (
    !Array.isArray(data) ||
    data.some(
      (i) =>
        !i ||
        !i.id ||
        typeof i.id !== 'string' ||
        !i.farmId ||
        typeof i.farmId !== 'string' ||
        (i.owner !== undefined && typeof i.owner !== 'string') ||
        !['failed', 'waiting'].includes(i.state) ||
        !i.kind ||
        typeof i.request?.path !== 'string' ||
        !['POST', 'PATCH', 'PUT'].includes(i.request.method) ||
        !Number.isInteger(i.attempts),
    ) ||
    new Set(data.map((i) => i.id)).size !== data.length
  )
    throw new OutboxStorageError();
  return data;
}

// SQLite may briefly be locked by a cache transaction. Never retry a network
// request here, and never treat corruption or disk exhaustion as a lock.
async function withBusyRetry<T>(operation: () => Promise<T> | T): Promise<T> {
  try {
    return await operation();
  } catch (error) {
    if (!(error instanceof Error) || !/(?:\bSQLITE_BUSY\b|database is locked)/i.test(error.message))
      throw error;
    await new Promise<void>((resolve) => setTimeout(resolve, 150));
    return operation();
  }
}

export class Outbox {
  private list: OutboxItem[] = [];
  private loaded: Promise<void> | null = null;
  private flushing: Promise<FlushResult> | null = null;
  private flushingOwner: string | null = null;
  private listeners = new Set<() => void>();
  private storage: KeyValueStorage;
  private owner: string | null = null;

  constructor(storage: KeyValueStorage) {
    this.storage = storage;
  }

  setStorage(storage: KeyValueStorage) {
    this.storage = storage;
    this.loaded = null;
    this.restored = false;
  }

  private writes = Promise.resolve();
  storageFailed = false;
  restored = false;
  load(): Promise<void> {
    this.loaded ??= Promise.resolve().then(async () => {
      try {
        this.list = decode(await withBusyRetry(() => this.storage.getItem(STORAGE_KEY)));
        this.restored = true;
        this.storageFailed = false;
      } catch {
        this.loaded = null;
        this.storageFailed = true;
        this.emit();
        throw new OutboxStorageError();
      }
      this.emit();
    });
    return this.loaded;
  }

  /** Serialize whole-list writes. Only publish a snapshot the device has acknowledged. */
  private change(edit: (rows: OutboxItem[]) => OutboxItem[]) {
    const op = this.writes.then(async () => {
      await this.load();
      const next = edit(this.list);
      if (next === this.list) return;
      try {
        const snapshot = JSON.stringify(next);
        await withBusyRetry(() => this.storage.setItem(STORAGE_KEY, snapshot));
      } catch {
        this.storageFailed = true;
        this.emit();
        throw new OutboxStorageError();
      }
      this.storageFailed = false;
      this.list = next;
      this.emit();
    });
    this.writes = op.catch(() => {});
    return op;
  }

  currentOwner() {
    return this.owner;
  }

  /** The signed-in person (null when signed out): only their own work is shown and sent. */
  setOwner(owner: string | null) {
    if (owner === this.owner) return;
    this.owner = owner;
    this.emit();
  }

  /** Bind delayed photo work to the initiating profile, not the session at timeout. */
  forWorker(userId: string, farmId: string) {
    const owner = `${userId}:${farmId}`;
    return { owner, isCurrent: () => this.owner === owner };
  }

  /** Owner is "account:farm"; an item kept before farms were part of it belongs to its own farm. */
  private mine(i: OutboxItem) {
    if (this.owner === null) return false;
    if (!i.owner || !this.owner.endsWith(':' + i.farmId)) return false;
    return (i.owner.includes(':') ? i.owner : i.owner + ':' + i.farmId) === this.owner;
  }

  items(farmId?: string): OutboxItem[] {
    return this.list.filter((i) => this.mine(i) && (!farmId || i.farmId === farmId));
  }

  /** Waiting items of the farm: while any wait, new work queues behind them so the order holds. */
  waiting(farmId: string) {
    return this.list.some((i) => this.mine(i) && i.farmId === farmId && i.state === 'waiting');
  }

  subscribe(listener: () => void) {
    this.listeners.add(listener);
    return () => {
      this.listeners.delete(listener);
    };
  }

  async add(item: Omit<OutboxItem, 'attempts' | 'state' | 'createdAt'> & { createdAt?: string }) {
    const owner = item.owner ?? this.owner;
    if (!owner || (owner.includes(':') && !owner.endsWith(':' + item.farmId)))
      throw new Error('OUTBOX_OWNER');
    await this.change((rows) => {
      const existing = rows.find((i) => i.id === item.id);
      if (existing) {
        const receipt = item.observation?.receipt;
        if (
          existing.owner !== owner ||
          existing.farmId !== item.farmId ||
          existing.kind !== item.kind ||
          existing.taskId !== item.taskId ||
          JSON.stringify(existing.request) !== JSON.stringify(item.request) ||
          existing.observation?.weightKg !== item.observation?.weightKg ||
          existing.observation?.readings?.observedAt !== item.observation?.readings?.observedAt ||
          existing.observation?.readings?.proof !== item.observation?.readings?.proof ||
          (receipt &&
            (receipt.id !== existing.observation?.receipt?.id ||
              receipt.kind !== existing.observation?.receipt?.kind)) ||
          existing.photo?.step !== item.photo?.step ||
          existing.photo?.takenAt !== item.photo?.takenAt ||
          !samePhoto(existing.photo, item.photo) ||
          existing.cowPhoto?.cattleId !== item.cowPhoto?.cattleId ||
          existing.cowPhoto?.photos.length !== item.cowPhoto?.photos.length ||
          item.cowPhoto?.photos.some((p, index) => !samePhoto(existing.cowPhoto?.photos[index], p))
        )
          throw new Error('OUTBOX_KEY');
        return rows;
      }
      return [
        ...rows,
        {
          ...item,
          owner,
          createdAt: item.createdAt ?? new Date().toISOString(),
          attempts: 0,
          state: item.issue === 'version' ? 'failed' : 'waiting',
        },
      ];
    });
  }

  async discard(id: string) {
    await this.change((rows) => rows.filter((i) => i.id !== id || !this.mine(i)));
  }

  async discardByPhotoUri(taskId: string, localUri: string) {
    await this.change((rows) =>
      rows.filter(
        (i) =>
          !(
            this.mine(i) &&
            i.kind === 'step-photo' &&
            i.taskId === taskId &&
            i.photo?.localUri === localUri
          ),
      ),
    );
  }

  /** Only a definitive rejection before the readings were received permits a new key. */
  async replacePreviews(id: string, newId: string, ids: string[]) {
    await this.change((rows) => {
      const current = rows.find((i) => i.id === id && this.mine(i));
      if (
        !current ||
        current.state !== 'failed' ||
        current.issue !== 'preview' ||
        !current.observation?.readings ||
        current.observation.receipt ||
        !newId ||
        rows.some((i) => i.id === newId) ||
        current.previous?.some((p) => p.id === newId)
      )
        throw new Error('OUTBOX_STALE');
      const original = current.request.body as { closeUps: { previewId: string }[] };
      if (
        ids.length !== 2 ||
        new Set(ids).size !== 2 ||
        ids.some((v) => !v) ||
        original.closeUps.length !== ids.length ||
        original.closeUps.some((c) => ids.includes(c.previewId))
      )
        throw new Error('OUTBOX_PREVIEW');
      const closeUps = original.closeUps.map((c, index) => ({ ...c, previewId: ids[index] }));
      const previous = [
        ...(current.previous ?? []),
        { id, request: current.request, createdAt: current.createdAt },
      ];
      return rows.map((row) =>
        row !== current
          ? row
          : {
              ...current,
              id: newId,
              previous,
              request: { ...current.request, body: { ...original, closeUps } },
              state: 'waiting',
              issue: undefined,
              error: undefined,
              attempts: 0,
              createdAt: new Date().toISOString(),
            },
      );
    });
  }

  async replaceConflict(
    id: string,
    newId: string,
    version: number,
    edit?: { progressPercent: number; progressNote: string },
  ) {
    await this.change((rows) => {
      const current = rows.find((i) => i.id === id && this.mine(i));
      if (
        !current ||
        current.issue !== 'version' ||
        current.state !== 'failed' ||
        !newId ||
        rows.some((i) => i.id === newId) ||
        current.previous?.some((i) => i.id === newId)
      )
        throw new Error('OUTBOX_STALE');
      const original = current.request.body as { expectedVersion: number };
      if (!Number.isSafeInteger(version) || version <= original.expectedVersion)
        throw new Error('OUTBOX_STALE');
      if (
        current.kind === 'task-progress' &&
        (!edit ||
          !Number.isInteger(edit.progressPercent) ||
          edit.progressPercent < 0 ||
          edit.progressPercent > 99 ||
          edit.progressNote.length > 2000)
      )
        throw new Error('OUTBOX_PROGRESS');
      const body = {
        ...original,
        expectedVersion: version,
        ...(current.kind === 'task-progress' && edit
          ? { progressPercent: edit.progressPercent, progressNote: edit.progressNote }
          : {}),
      };
      const previous = [
        ...(current.previous ?? []),
        { id, request: current.request, createdAt: current.createdAt },
      ];
      return rows.map((i) =>
        i !== current
          ? i
          : {
              ...i,
              id: newId,
              request: { ...i.request, body },
              previous,
              createdAt: new Date().toISOString(),
              issue: undefined,
              error: undefined,
              attempts: 0,
              state: 'waiting',
            },
      );
    });
  }

  async recordHealthReceipt(id: string, receipt: { kind: 'late' | 'normal'; id: string }) {
    await this.change((rows) =>
      rows.map((item) =>
        this.mine(item) && item.id === id && item.observation && !item.observation.receipt
          ? { ...item, observation: { ...item.observation, receipt } }
          : item,
      ),
    );
  }

  async markPhotoScanning(id: string, localUri: string, scanId: string) {
    await this.change((rows) =>
      rows.map((item) => {
        if (!this.mine(item) || item.id !== id) return item;
        if (item.photo?.localUri === localUri && !item.photo.attachmentId)
          return { ...item, photo: { ...item.photo, scanId } };
        if (!item.cowPhoto) return item;
        const photos = item.cowPhoto.photos.map((p) =>
          p.localUri === localUri && !p.attachmentId ? { ...p, scanId } : p,
        );
        return { ...item, cowPhoto: { ...item.cowPhoto, photos } };
      }),
    );
  }

  /** Checkpoints a scanned attachmentId onto a queued `step-photo` so retries bind without re-uploading bytes. */
  async updatePhotoAttachment(id: string, attachmentId: string) {
    await this.change((rows) =>
      rows.map((i) =>
        this.mine(i) && i.id === id && i.photo
          ? { ...i, photo: { ...i.photo, scanId: undefined, attachmentId } }
          : i,
      ),
    );
  }

  /** Checkpoints a scanned attachmentId onto one file of a queued `cow-photo` item. */
  async updateCowPhotoAttachment(id: string, localUri: string, attachmentId: string) {
    await this.change((rows) =>
      rows.map((i) =>
        this.mine(i) && i.id === id && i.cowPhoto
          ? {
              ...i,
              cowPhoto: {
                ...i.cowPhoto,
                photos: i.cowPhoto.photos.map((p) =>
                  p.localUri === localUri ? { ...p, scanId: undefined, attachmentId } : p,
                ),
              },
            }
          : i,
      ),
    );
  }

  // Delivery checkpoints each photo in order. Normal readings upload only the
  // last (separation proof) photo; their skin photos belong to the original scan.
  healthPhotoToRetake(item: OutboxItem) {
    const photos = item.cowPhoto?.photos;
    const { receipt, readings } = item.observation ?? {};
    if (
      item.kind !== 'health-report' ||
      item.state !== 'failed' ||
      !item.retake ||
      !receipt?.id ||
      !photos ||
      !this.mine(item) ||
      !this.list.includes(item)
    )
      return;
    if (receipt.kind === 'normal' && readings) {
      const proof = photos.at(-1);
      return readings.proof && !proof?.attachmentId ? proof : undefined;
    }
    return photos.find((photo) => !photo.attachmentId);
  }

  async replaceHealthPhoto(
    item: OutboxItem,
    shot: Pick<OutboxCowPhotoPayload['photos'][number], 'localUri' | 'width' | 'height'>,
  ) {
    await this.change((rows) => {
      const old = this.healthPhotoToRetake(item);
      if (
        !old ||
        !item.cowPhoto ||
        !shot.localUri ||
        item.cowPhoto.photos.some((p) => p.localUri === shot.localUri)
      )
        throw new Error('OUTBOX_STALE');
      const { localUri, width, height } = shot;
      const photos = item.cowPhoto.photos.map((p) => (p === old ? { localUri, width, height } : p));
      const cowPhoto = { ...item.cowPhoto, photos };
      return rows.map((row) =>
        row !== item
          ? row
          : {
              ...row,
              cowPhoto,
              state: 'waiting',
              issue: undefined,
              error: undefined,
              retake: undefined,
            },
      );
    });
  }

  /** A refused item, sent again by hand (after the worker fixed what was wrong elsewhere). */
  async retry(id: string) {
    await this.change((rows) =>
      rows.map((i) =>
        this.mine(i) &&
        i.id === id &&
        i.state === 'failed' &&
        !i.retake &&
        (!i.issue || (i.issue === 'dependency' && !this.blocked(i)))
          ? { ...i, state: 'waiting', issue: undefined, error: undefined }
          : i,
      ),
    );
  }

  /**
   * Keep task order when one item stalls. Transport failures and server backoff pause the whole run.
   */
  flush(
    send: (item: OutboxItem, isCurrent: () => boolean) => Promise<void | 'skipped'>,
    describe: (e: unknown) => string,
    afterRemoval?: (item: OutboxItem) => void,
  ): Promise<FlushResult> {
    const owner = this.owner;
    if (this.flushing) {
      if (owner === this.flushingOwner) return this.flushing;
      // A different worker needs a fresh run, not the previous worker's receipt.
      return this.flushing.then(() => {
        if (owner !== this.owner) return { sent: 0, failed: 0, offline: false };
        return this.flush(send, describe, afterRemoval);
      });
    }
    this.flushingOwner = owner;
    this.flushing = (async () => {
      await this.load();
      const result: FlushResult = { sent: 0, failed: 0, offline: false };
      const deferredTasks = new Set<string>();
      for (const item of [...this.list]) {
        // A scan can outlive a retake or sign-out. Check by id: checkpoints replace the object.
        const isCurrent = () =>
          owner === this.owner &&
          this.list.some((i) => i.id === item.id && i.state === 'waiting' && this.mine(i));
        if (item.state !== 'waiting' || !isCurrent()) continue;
        if (item.taskId && deferredTasks.has(item.taskId)) continue;
        if (this.blocked(item)) {
          await this.change((rows) =>
            rows.map((i) =>
              i.id !== item.id ? i : { ...i, state: 'failed', issue: 'dependency' },
            ),
          );
          result.failed++;
          continue;
        }
        try {
          if ((await send(item, isCurrent)) === 'skipped') continue;
        } catch (e) {
          if (e instanceof OutboxStorageError) throw e;
          const issue = classifyIssue(e, item);
          const code = (e as { code?: unknown } | null)?.code;
          if (isRetryable(e)) {
            if (isCurrent())
              await this.change((rows) =>
                rows.map((i) =>
                  i.id === item.id
                    ? { ...i, attempts: i.attempts + 1, issue: issue ?? 'uncertain' }
                    : i,
                ),
              );
            // An unreadable file, missing receipt or pending scan does not imply loss of connectivity.
            if (!issue || code === 'PHOTO_SCAN_TIMEOUT') {
              if (item.taskId && isCurrent()) deferredTasks.add(item.taskId);
              continue;
            }
            result.offline = true;
            break;
          }
          if (!isCurrent()) continue;
          const retake =
            (item.kind === 'step-photo' ||
              item.kind === 'cow-photo' ||
              item.kind === 'health-report') &&
            (code === 'PHOTO_REJECTED' || code === 'LOCAL_FILE_MISSING')
              ? code
              : undefined;
          await this.change((rows) =>
            rows.map((i) =>
              i.id === item.id
                ? {
                    ...i,
                    attempts: i.attempts + 1,
                    state: 'failed',
                    error: describe(e),
                    retake,
                    issue,
                  }
                : i,
            ),
          );
          result.failed++;
          continue;
        }
        if (!this.list.some((i) => i.id === item.id)) continue;
        await this.change((rows) => rows.filter((i) => i.id !== item.id));
        afterRemoval?.(item);
        result.sent++;
      }
      return result;
    })().finally(() => {
      this.flushing = null;
      this.flushingOwner = null;
    });
    return this.flushing;
  }

  blocked(item: Pick<OutboxItem, 'taskId' | 'kind' | 'id' | 'farmId'>) {
    if (!item.taskId) return false;
    for (const i of this.items(item.farmId)) {
      if (i.id === item.id) break;
      if (
        i.taskId === item.taskId &&
        (item.kind === 'hand-in' ||
          i.kind === 'task-start' ||
          (item.kind === 'task-progress' && i.kind === 'task-progress'))
      )
        return true;
    }
    return false;
  }

  private emit() {
    for (const l of this.listeners) l();
  }
}

/**
 * Sends a command now, or, with no signal (or other work of the farm still waiting, so the order holds), keeps it to
 * send later under the same key. A refusal from the server is the caller's to show, as before.
 */
export async function sendOrQueue<T>(
  outbox: Outbox,
  item: Omit<OutboxItem, 'attempts' | 'state' | 'createdAt'>,
  call: () => Promise<T>,
): Promise<{ queued: false; value: T } | { queued: true }> {
  const owner = item.owner ?? outbox.currentOwner();
  await outbox.load();
  if (!owner || owner !== outbox.currentOwner() || !owner.endsWith(':' + item.farmId))
    throw new Error('OUTBOX_OWNER');
  if (outbox.waiting(item.farmId) || outbox.blocked(item)) {
    await outbox.add({ ...item, owner });
    return { queued: true };
  }
  try {
    return { queued: false, value: await call() };
  } catch (e) {
    const issue = classifyIssue(e, item);
    if (issue !== 'uncertain' && issue !== 'busy' && issue !== 'version') throw e;
    await outbox.add({ ...item, owner, issue });
    return { queued: true };
  }
}

/** Now as the server writes farm times: local date-time with no offset (2026-11-23T01:53:00). */
export const localStamp = (d = new Date()) =>
  new Date(d.getTime() - d.getTimezoneOffset() * 60_000).toISOString().slice(0, 19);
