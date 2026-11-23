import { useCallback, useSyncExternalStore } from 'react';
import { Directory, File, Paths } from 'expo-file-system';

// Photos taken for a task's steps: copied into the app's documents (a camera cache file can be cleared) with the time
// they were taken, then sent — uploaded, scanned and bound to the step. Each keeps where its sending stands in a small
// index per task, so a photo whose sending failed (or the app closed meanwhile) can be sent again. Where the file
// system is not available (the web preview) they live for the session only.

export type PhotoState = 'sending' | 'sent' | 'failed';

export interface StepPhoto {
  uri: string;
  /** ISO time the photo was taken. */
  takenAt: string;
  width: number;
  height: number;
  state: PhotoState;
  /** Set once the upload was scanned, so sending again only binds it. */
  attachmentId?: string;
}

/** Sends one photo of a step: uploads it (reporting the attachment once scanned) and binds it to the step. */
export type SendPhoto = (
  step: number,
  photo: StepPhoto,
  uploaded: (attachmentId: string) => void,
) => Promise<void>;

type Index = Record<number, StepPhoto[]>;
const memory = new Map<string, Index>();
const listeners = new Map<string, Set<() => void>>();

const folder = (taskId: string) => new Directory(Paths.document, 'evidence', taskId);

const readIndex = (taskId: string): Index => {
  const kept = memory.get(taskId);
  if (kept) return kept;
  let index: Index = {};
  try {
    const file = new File(folder(taskId), 'index.json');
    if (file.exists) index = JSON.parse(file.textSync()) as Index;
  } catch {
    // Nothing kept.
  }
  // Read from disk, nothing is being sent any more: what was not sent can be sent again.
  for (const step of Object.keys(index)) {
    index[Number(step)] = index[Number(step)].map((p) =>
      p.state === 'sent' ? p : { ...p, state: 'failed' },
    );
  }
  memory.set(taskId, index);
  return index;
};

/** Changes one task's index, keeps it, and tells the screens showing it. */
const change = (taskId: string, fn: (index: Index) => Index) => {
  const next = fn(readIndex(taskId));
  memory.set(taskId, next);
  try {
    new File(folder(taskId), 'index.json').writeSync(JSON.stringify(next));
  } catch {
    // Session only (web preview).
  }
  listeners.get(taskId)?.forEach((l) => l());
};

const patch = (taskId: string, step: number, uri: string, fields: Partial<StepPhoto>) =>
  change(taskId, (now) => ({
    ...now,
    [step]: (now[step] ?? []).map((p) => (p.uri === uri ? { ...p, ...fields } : p)),
  }));

/** Keeps a photo the camera just took for step `index`; returns where it is now. */
const keep = (
  taskId: string,
  index: number,
  shot: { uri: string; width: number; height: number },
): StepPhoto => {
  const photo = {
    uri: shot.uri,
    takenAt: new Date().toISOString(),
    width: shot.width,
    height: shot.height,
    state: 'sending' as const,
  };
  try {
    const dir = folder(taskId);
    dir.create({ intermediates: true, idempotent: true });
    const target = new File(dir, `${index}-${Date.now()}.jpg`);
    new File(shot.uri).copySync(target);
    return { ...photo, uri: target.uri };
  } catch {
    return photo;
  }
};

/** The photos of one task's steps: taking one sends it; one not sent can be sent again or dropped. */
/** Takes a sent photo off its step on the server (useTaskRun's unsendPhoto). */
export type UnsendPhoto = (attachmentId: string) => Promise<void>;

export function useStepPhotos(taskId: string, send: SendPhoto, unsend?: UnsendPhoto) {
  const subscribe = useCallback(
    (listener: () => void) => {
      const set = listeners.get(taskId) ?? new Set();
      set.add(listener);
      listeners.set(taskId, set);
      return () => {
        set.delete(listener);
      };
    },
    [taskId],
  );
  const index = useSyncExternalStore(subscribe, () => readIndex(taskId));

  const run = useCallback(
    (step: number, photo: StepPhoto) => {
      patch(taskId, step, photo.uri, { state: 'sending' });
      send(step, photo, (attachmentId) => patch(taskId, step, photo.uri, { attachmentId })).then(
        () => patch(taskId, step, photo.uri, { state: 'sent' }),
        () => patch(taskId, step, photo.uri, { state: 'failed' }),
      );
    },
    [taskId, send],
  );

  const add = useCallback(
    (step: number, shot: { uri: string; width: number; height: number }) => {
      const photo = keep(taskId, step, shot);
      change(taskId, (now) => ({ ...now, [step]: [...(now[step] ?? []), photo] }));
      run(step, photo);
    },
    [taskId, run],
  );

  const retry = useCallback(
    (step: number, uri: string) => {
      const photo = readIndex(taskId)[step]?.find((p) => p.uri === uri);
      if (photo && photo.state === 'failed') run(step, photo);
    },
    [taskId, run],
  );

  const remove = useCallback(
    async (step: number, uri: string) => {
      const photo = readIndex(taskId)[step]?.find((p) => p.uri === uri);
      if (!photo || photo.state === 'sending') return;
      // One the server has is taken off its step there first (while the work is open; afterwards the server refuses).
      if (photo.state === 'sent') {
        if (!unsend || !photo.attachmentId) return;
        await unsend(photo.attachmentId);
      }
      change(taskId, (now) => ({ ...now, [step]: (now[step] ?? []).filter((p) => p.uri !== uri) }));
      try {
        new File(uri).delete();
      } catch {
        // Already gone.
      }
    },
    [taskId, unsend],
  );

  return { photos: index, add, retry, remove };
}
