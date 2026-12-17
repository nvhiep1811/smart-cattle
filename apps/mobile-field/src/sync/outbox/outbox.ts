import type { KeyValueStorage } from '../storage/types';

/**
 * Work done with no signal waits here, in the order it was done, and goes to the server once the phone is back
 * online. Every item keeps the Idempotency-Key it was first sent with: a send whose answer was lost, sent again, is
 * applied once by the server (it replays its receipt), so nothing is ever written twice.
 */

export type OutboxKind =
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
  /** The work it belongs to, to refresh its screens once sent. */
  taskId?: string;
  /** Who did it, in which farm ("account:farm"): sent only under that person's own session in that farm. */
  owner?: string;
  createdAt: string;
  attempts: number;
  /** waiting: sent when online; failed: the server refused it (shown, never sent again on its own). */
  state: 'waiting' | 'failed';
  error?: string;
  retake?: 'PHOTO_REJECTED' | 'LOCAL_FILE_MISSING';
};

export type FlushResult = { sent: number; failed: number; offline: boolean };

/** No answer at all (no signal, server unreachable) or a busy server: try again later, unchanged. */
export const isRetryable = (e: unknown) => {
  const status = (e as { status?: unknown } | null)?.status;
  return (
    typeof status !== 'number' || status === 0 || status === 408 || status === 429 || status >= 500
  );
};

/** The phone had no signal: the call never reached the server. */
export const isOffline = (e: unknown) => (e as { status?: unknown } | null)?.status === 0;

const STORAGE_KEY = 'smartcattle_outbox_v1';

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
  }

  load(): Promise<void> {
    this.loaded ??= (async () => {
      try {
        const raw = await this.storage.getItem(STORAGE_KEY);
        const parsed = raw ? (JSON.parse(raw) as OutboxItem[]) : [];
        // Anything added before the stored list was read stays, after it.
        const known = new Set(parsed.map((i) => i.id));
        this.list = [...parsed, ...this.list.filter((i) => !known.has(i.id))];
      } catch {
        // A damaged file loses the queue; the work itself shows as not done and can be done again.
      }
      this.emit();
    })();
    return this.loaded;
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
    const owner = !i.owner
      ? this.owner
      : i.owner.includes(':')
        ? i.owner
        : `${i.owner}:${i.farmId}`;
    return owner === this.owner;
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
    await this.load();
    if (this.list.some((i) => i.id === item.id)) return;
    this.list.push({
      ...item,
      owner: item.owner ?? this.owner ?? undefined,
      createdAt: item.createdAt ?? new Date().toISOString(),
      attempts: 0,
      state: 'waiting',
    });
    await this.save();
  }

  async discard(id: string) {
    await this.load();
    this.list = this.list.filter((i) => i.id !== id);
    await this.save();
  }

  /** Removes a pending offline `step-photo` when the worker deletes or retakes it before upload. */
  async discardByPhotoUri(taskId: string, localUri: string) {
    await this.load();
    const before = this.list.length;
    this.list = this.list.filter(
      (i) => !(i.kind === 'step-photo' && i.taskId === taskId && i.photo?.localUri === localUri),
    );
    if (this.list.length !== before) await this.save();
  }

  async markPhotoScanning(id: string, localUri: string, scanId: string) {
    await this.load();
    this.list = this.list.map((item) => {
      if (item.id !== id) return item;
      if (item.photo?.localUri === localUri && !item.photo.attachmentId)
        return { ...item, photo: { ...item.photo, scanId } };
      if (!item.cowPhoto) return item;
      const photos = item.cowPhoto.photos.map((p) =>
        p.localUri === localUri && !p.attachmentId ? { ...p, scanId } : p,
      );
      return { ...item, cowPhoto: { ...item.cowPhoto, photos } };
    });
    await this.save();
  }

  /** Checkpoints a scanned attachmentId onto a queued `step-photo` so retries bind without re-uploading bytes. */
  async updatePhotoAttachment(id: string, attachmentId: string) {
    await this.load();
    this.list = this.list.map((i) =>
      i.id === id && i.photo ? { ...i, photo: { ...i.photo, scanId: undefined, attachmentId } } : i,
    );
    await this.save();
  }

  /** Checkpoints a scanned attachmentId onto one file of a queued `cow-photo` item. */
  async updateCowPhotoAttachment(id: string, localUri: string, attachmentId: string) {
    await this.load();
    this.list = this.list.map((i) =>
      i.id === id && i.cowPhoto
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
    );
    await this.save();
  }

  /** A refused item, sent again by hand (after the worker fixed what was wrong elsewhere). */
  async retry(id: string) {
    await this.load();
    this.list = this.list.map((i) =>
      i.id === id && !i.retake ? { ...i, state: 'waiting', error: undefined } : i,
    );
    await this.save();
  }

  /**
   * Sends the waiting items in order. One that gets no answer stops the run (still no signal: the rest wait behind it);
   * one the server refuses is marked failed and the run goes on. Only one run at a time.
   */
  flush(
    send: (item: OutboxItem, isCurrent: () => boolean) => Promise<void | 'skipped'>,
    describe: (e: unknown) => string,
  ): Promise<FlushResult> {
    const owner = this.owner;
    if (this.flushing) {
      if (owner === this.flushingOwner) return this.flushing;
      // A different worker needs a fresh run, not the previous worker's receipt.
      return this.flushing.then(() => {
        if (owner !== this.owner) return { sent: 0, failed: 0, offline: false };
        return this.flush(send, describe);
      });
    }
    this.flushingOwner = owner;
    this.flushing = (async () => {
      await this.load();
      const result: FlushResult = { sent: 0, failed: 0, offline: false };
      for (const item of [...this.list]) {
        // A scan can outlive a retake or sign-out. Check by id: checkpoints replace the object.
        const isCurrent = () =>
          owner === this.owner &&
          this.list.some((i) => i.id === item.id && i.state === 'waiting' && this.mine(i));
        if (item.state !== 'waiting' || !isCurrent()) continue;
        try {
          // Cancellation before binding is not a receipt. An acknowledged send, however,
          // must leave the queue even if its owner signed out while it was in flight.
          if ((await send(item, isCurrent)) === 'skipped') continue;
          if (!this.list.some((i) => i.id === item.id)) continue;
          this.list = this.list.filter((i) => i.id !== item.id);
          result.sent++;
        } catch (e) {
          if (isRetryable(e)) {
            if (isCurrent()) {
              this.list = this.list.map((i) =>
                i.id === item.id ? { ...i, attempts: i.attempts + 1 } : i,
              );
            }
            result.offline = true;
            break;
          }
          if (!isCurrent()) continue;
          const code = (e as { code?: unknown }).code;
          const retake =
            (item.kind === 'step-photo' || item.kind === 'cow-photo') &&
            (code === 'PHOTO_REJECTED' || code === 'LOCAL_FILE_MISSING')
              ? code
              : undefined;
          this.list = this.list.map((i) =>
            i.id === item.id
              ? { ...i, attempts: i.attempts + 1, state: 'failed', error: describe(e), retake }
              : i,
          );
          result.failed++;
        }
        await this.save();
      }
      await this.save();
      return result;
    })().finally(() => {
      this.flushing = null;
      this.flushingOwner = null;
    });
    return this.flushing;
  }

  private async save() {
    try {
      await this.storage.setItem(STORAGE_KEY, JSON.stringify(this.list));
    } catch {
      // Kept in memory for this run of the app.
    }
    this.emit();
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
  await outbox.load();
  if (outbox.waiting(item.farmId)) {
    await outbox.add(item);
    return { queued: true };
  }
  try {
    return { queued: false, value: await call() };
  } catch (e) {
    if (!isOffline(e)) throw e;
    await outbox.add(item);
    return { queued: true };
  }
}

/** Now as the server writes farm times: local date-time with no offset (2026-11-23T01:53:00). */
export const localStamp = (d = new Date()) =>
  new Date(d.getTime() - d.getTimezoneOffset() * 60_000).toISOString().slice(0, 19);
