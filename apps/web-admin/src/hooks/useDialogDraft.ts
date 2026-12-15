import { useCallback, useEffect, useRef, useState } from 'react';
import { useAuth } from '@/hooks/useAuth';
import { useFarmSession } from '@/hooks/useFarmSession';
import { usePlatformSession } from '@/hooks/usePlatformSession';
import { clearDraft, readDraft, writeDraft } from '@/utils/drafts';

const VERSION = 1;
const same = (a: unknown, b: unknown) => JSON.stringify(a) === JSON.stringify(b);

/**
 * A dialog that keeps what was typed when it closes without being sent (a press outside, Esc, the close button) and
 * gives it back the next time it opens: utils/drafts, one per form, user and farm, gone once sent, after a day, or at
 * sign-out. Only fields changed from their starting value are kept, so an untouched dialog leaves nothing behind and
 * never covers fresher data. `form` names the form and, for an edit, the record (`barn-setup:<id>`); null keeps
 * nothing (plain useState). Never for secrets (passwords, codes).
 *
 *   const draft = useDialogDraft(`feed-type:${id ?? 'new'}`);
 *   const [name, setName] = draft.useField('name', initial.name);
 *   … on success: draft.clear();
 */
export const useDialogDraft = (form: string | null) => {
  const userId = useAuth().user?.id ?? '';
  const farmId = useFarmSession().currentFarmId ?? '';
  return useScopedDialogDraft(form, userId, farmId);
};

// Platform admins have no farm session. Keep their drafts separate from tenant forms.
export const usePlatformDialogDraft = (form: string) => {
  const userId = usePlatformSession().user?.id ?? '';
  return useScopedDialogDraft(form, userId, 'platform');
};

const useScopedDialogDraft = (form: string | null, userId: string, farmId: string) => {
  const on = !!form && !!userId;
  const [stored] = useState<Record<string, unknown>>(() =>
    on ? (readDraft<Record<string, unknown>>(form, VERSION, userId, farmId)?.fields ?? {}) : {},
  );
  const changed = useRef<Record<string, unknown>>({ ...stored });
  const cleared = useRef(false);

  const persist = useCallback(() => {
    if (!on || cleared.current) return;
    if (Object.keys(changed.current).length)
      writeDraft(form, VERSION, userId, farmId, changed.current);
    else clearDraft(form, userId, farmId);
  }, [on, form, userId, farmId]);

  /** useState for one field of the form, started from the kept draft when there is one. */
  const useField = <T>(name: string, initial: T | (() => T)) => {
    const [start] = useState<T>(() =>
      typeof initial === 'function' ? (initial as () => T)() : initial,
    );
    const [value, setValue] = useState<T>(() =>
      name in stored && typeof stored[name] === typeof start ? (stored[name] as T) : start,
    );
    useEffect(() => {
      if (same(value, start)) delete changed.current[name];
      else changed.current[name] = value;
      persist();
    }, [name, value, start]);
    return [value, setValue] as const;
  };

  /** The form was sent (or deliberately thrown away): forget the draft. */
  const clear = useCallback(() => {
    cleared.current = true;
    changed.current = {};
    if (on) clearDraft(form, userId, farmId);
  }, [on, form, userId, farmId]);

  return { useField, clear, restored: Object.keys(stored).length > 0 };
};
