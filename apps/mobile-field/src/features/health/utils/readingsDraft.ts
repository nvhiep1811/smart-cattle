import { Directory, File, Paths } from 'expo-file-system';
import type { Photo, Preview } from '@/api/scan.api';
import {
  addCloseUp,
  CLOSE_UPS,
  emptySet,
  sanitizeRestoredSkinSet,
  type SkinSetDraft,
} from './skinSet';

// The readings being typed for a cow, kept briefly while the worker walks away (to take a sick cow apart, before
// sending) and across the app closing: in memory, and on disk where there is a file system — photos copied into the
// app's documents, as a camera cache file can be cleared. Kept 15 minutes (matching the server's AI preview TTL) so
// abandoned drafts from earlier sessions never pollute a new check with old photos.

const KEEP_MS = 15 * 60 * 1000;

/** A skin scan taken on the AI tab, carried into the cow's readings. */
export type DraftShot = {
  key: string;
  photo: Photo;
  ai: boolean;
  /** Read already (done) or to be read again (error): a look under way when the app closed is lost. */
  state: 'done' | 'error';
  preview: Preview | null;
  out?: string | null;
};

export type ReadingsDraft = {
  tempText: string;
  kgText: string;
  /** Khoẻ ticked (absent in drafts kept before it existed). */
  well?: boolean;
  picked: string[];
  extra: string[];
  note: string;
  /** The skin set as it went (skinSet.ts): side photos kept by the server, close-ups read. */
  skin: SkinSetDraft;
  /** Where the cow was taken (a barn id, or IN_PLACE), and the photo of it there. */
  place: string | null;
  proof: Photo | null;
  savedAt: number;
};

const memory = new Map<string, ReadingsDraft>();
const keyOf = (cattleId: string, taskId?: string) => `${cattleId}:${taskId ?? 'new'}`;
const folder = () => new Directory(Paths.document, 'readings-draft');
const fileOf = (key: string) => new File(folder(), `${key.replace(/[^A-Za-z0-9-]/g, '_')}.json`);
const web = () => (typeof localStorage === 'undefined' ? null : localStorage);
const webKey = (key: string) => `smartcattle_readings_draft_${key}`;
// A photo the web made lives in this page only (blob:, data:); it is not kept in its storage.
const lasting = (p: Photo) => !/^(blob|data):/.test(p.uri);

// Each photo is copied once, however often the draft is kept.
const copies = new Map<string, string>();

/** Copies a photo into the drafts' folder; where that cannot be done (web), the photo as it is. */
function copied(p: Photo): Photo {
  if (!lasting(p) || p.uri.includes('/readings-draft/')) return p;
  const done = copies.get(p.uri);
  if (done) return { ...p, uri: done };
  try {
    const dir = folder();
    dir.create({ intermediates: true, idempotent: true });
    const target = new File(dir, `${Date.now()}-${Math.random().toString(36).slice(2, 8)}.jpg`);
    new File(p.uri).copySync(target);
    copies.set(p.uri, target.uri);
    return { ...p, uri: target.uri };
  } catch {
    return p;
  }
}

export function loadDraft(cattleId: string, taskId?: string): ReadingsDraft | null {
  const key = keyOf(cattleId, taskId);
  let draft = memory.get(key) ?? null;
  if (!draft) {
    try {
      const file = fileOf(key);
      if (file.exists) draft = JSON.parse(file.textSync()) as ReadingsDraft;
    } catch {
      // No file system (web).
    }
  }
  if (!draft) {
    try {
      const raw = web()?.getItem(webKey(key));
      if (raw) draft = JSON.parse(raw) as ReadingsDraft;
    } catch {
      // Nothing kept.
    }
  }
  if (!draft) return null;
  if (Date.now() - draft.savedAt > KEEP_MS) {
    memory.set(key, draft);
    dropDraft(cattleId, taskId);
    return null;
  }
  // A draft kept before skin sets has none: its set is taken again.
  const skin = draft.skin ? sanitizeRestoredSkinSet(draft.skin, draft.savedAt) : emptySet();
  draft = { ...draft, skin };
  memory.set(key, draft);
  return draft;
}

/** Keeps the draft; an empty one is dropped. */
export function saveDraft(
  cattleId: string,
  taskId: string | undefined,
  draft: Omit<ReadingsDraft, 'savedAt'>,
) {
  const key = keyOf(cattleId, taskId);
  const empty =
    !draft.tempText &&
    !draft.kgText &&
    !draft.well &&
    !draft.picked.length &&
    !draft.extra.length &&
    !draft.note.trim() &&
    !draft.skin.sides.length &&
    !draft.skin.closeUps.length &&
    !draft.proof;
  if (empty) return dropDraft(cattleId, taskId);
  const kept: ReadingsDraft = {
    ...draft,
    skin: {
      sides: draft.skin.sides.map((s) => ({ ...s, photo: copied(s.photo) })),
      closeUps: draft.skin.closeUps.map((c) => ({ ...c, photo: copied(c.photo) })),
    },
    proof: draft.proof ? copied(draft.proof) : null,
    savedAt: Date.now(),
  };
  memory.set(key, kept);
  try {
    folder().create({ intermediates: true, idempotent: true });
    fileOf(key).write(JSON.stringify(kept));
    return;
  } catch {
    // No file system (web): the typed values go in its storage.
  }
  try {
    web()?.setItem(
      webKey(key),
      JSON.stringify({
        ...kept,
        skin: {
          sides: kept.skin.sides.filter((s) => lasting(s.photo)),
          closeUps: kept.skin.closeUps.filter((c) => lasting(c.photo)),
        },
        proof: kept.proof && lasting(kept.proof) ? kept.proof : null,
      }),
    );
  } catch {
    // Storage full or blocked: memory only.
  }
}

/**
 * A skin scan taken on the AI tab, put into the cow's readings as a close-up of its skin set, to be pinned on a side
 * there. Not kept when the set has its two close-ups or holds it already.
 */
export function keepScan(cattleId: string, taskId: string | undefined, shot: DraftShot) {
  const now = loadDraft(cattleId, taskId);
  const base: Omit<ReadingsDraft, 'savedAt'> = now ?? {
    tempText: '',
    kgText: '',
    well: false,
    picked: [],
    extra: [],
    note: '',
    skin: emptySet(),
    place: null,
    proof: null,
  };
  if (base.skin.closeUps.some((c) => c.key === shot.key)) return;
  // Never silently discard a brand-new scan: if the draft already holds two close-ups, replace the oldest one.
  const trimmedSkin: SkinSetDraft =
    base.skin.closeUps.length >= CLOSE_UPS
      ? { ...base.skin, closeUps: base.skin.closeUps.slice(1) }
      : base.skin;
  const skin = addCloseUp(trimmedSkin, {
    key: shot.key,
    side: null,
    pin: null,
    photo: shot.photo,
    state: shot.preview || shot.out ? 'done' : 'error',
    id: shot.preview?.id ?? null,
    expiresAt: shot.preview?.expiresAt ?? null,
    label: shot.preview?.result.predictedLabel ?? null,
    confidence: shot.preview?.result.confidence ?? null,
    out: shot.out ?? null,
  });
  if (skin === trimmedSkin) return;
  saveDraft(cattleId, taskId, { ...base, skin });
}

export function dropDraft(cattleId: string, taskId?: string) {
  const key = keyOf(cattleId, taskId);
  const draft = memory.get(key);
  memory.delete(key);
  try {
    web()?.removeItem(webKey(key));
  } catch {
    // Nothing kept.
  }
  try {
    fileOf(key).delete();
  } catch {
    // Nothing kept, or no file system.
  }
  for (const p of [
    ...(draft?.skin.sides.map((s) => s.photo) ?? []),
    ...(draft?.skin.closeUps.map((c) => c.photo) ?? []),
    ...(draft?.proof ? [draft.proof] : []),
  ])
    if (p.uri.includes('/readings-draft/'))
      try {
        new File(p.uri).delete();
      } catch {
        // Already gone.
      }
}
