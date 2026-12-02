import { t } from '@lingui/core/macro';
import { onlineManager } from '@tanstack/react-query';
import { router, useFocusEffect } from 'expo-router';
import { useCallback, useEffect, useRef, useState } from 'react';
import type { EvidenceValue, TaskSpec } from '@/api/acceptance.api';
import { ApiError } from '@/api/errors';
import { useProfile } from '@/features/auth';
import { outbox } from '@/sync';
import { toSend } from '../utils/stepDraft';
import { useStepDraft } from './useStepDraft';

interface UseStepRunOptions {
  id: string;
  spec: TaskSpec | undefined;
  taskStatus: string | undefined;
  readOnly: boolean;
  lastAt: number;
  /** Default step index when no usable draft exists yet (first undone step, or 0 in read-only). */
  defaultAt: number;
  /** Maps an evidence index (`spec.evidence[i]`) to the screen's 0-based step index. */
  stepOfEvidence: (evidenceIndex: number) => number;
  /** Human-readable step title for a 0-based step index (used when pinpointing a failing step on submit). */
  stepLabel: (stepIndex: number) => string;
  submit: { mutateAsync: (items: { index: number; value: EvidenceValue }[]) => Promise<unknown> };
  handIn: (note?: string | null) => Promise<unknown>;
}

/**
 * Shared state and lifecycle for step-based run screens (`FeedRunScreen`, `StepRunScreen`):
 * - Reads/writes local step drafts and remembers the active step on every move once a draft exists.
 * - Flushes & silently pushes changed draft values on step transitions and screen blur/unmount.
 * - On hand-in (`submitAndHandIn`), requires every pending draft value to save first, jumps to and names any step
 *   rejected by 4xx validation, then hands in and clears the draft.
 */
export function useStepRun({
  id,
  spec,
  taskStatus,
  readOnly,
  lastAt,
  defaultAt,
  stepOfEvidence,
  stepLabel,
  submit,
  handIn,
}: UseStepRunOptions) {
  const { farmId } = useProfile();
  const { draft, setValue, setWhy, setAt, flush, clear } = useStepDraft(
    id,
    spec,
    taskStatus,
    readOnly,
  );
  const [step, setStep] = useState<number | null>(null);
  const [entry, setEntry] = useState<number | null>(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const handedInRef = useRef(false);
  const lastPushedRef = useRef('');
  const unmountRef = useRef({ farmId, readOnly, spec, flush, submit });

  const [forId, setForId] = useState(id);
  if (forId !== id) {
    setForId(id);
    setStep(null);
    setEntry(null);
    setError(null);
  }

  useEffect(() => {
    handedInRef.current = false;
    lastPushedRef.current = '';
  }, [id]);

  useEffect(() => {
    unmountRef.current = { farmId, readOnly, spec, flush, submit };
  }, [farmId, readOnly, spec, flush, submit]);

  // Tabs keeps `/run/[id]` mounted across navigations: flush/push on blur or unmount and reset step state for next open.
  useFocusEffect(
    useCallback(
      () => () => {
        const { farmId: fId, readOnly: ro, spec: sp, flush: fl, submit: sub } = unmountRef.current;
        if (!ro && !handedInRef.current && sp) {
          const d = fl();
          // Offline/queued work stays in StepDraft until hand-in queues one clean `step-evidence` right before `hand-in`.
          if (onlineManager.isOnline() && !outbox.waiting(fId)) {
            const items = toSend(d, sp);
            const sig = JSON.stringify(items);
            if (items.length > 0 && lastPushedRef.current !== sig) {
              lastPushedRef.current = sig;
              sub.mutateAsync(items).catch(() => undefined);
            }
          }
        }
        setStep(null);
        setEntry(null);
      },
      [],
    ),
  );

  const opened = readOnly ? 0 : draft ? Math.min(draft.at, lastAt) : Math.min(defaultAt, lastAt);
  if (spec && entry === null) setEntry(opened);
  const at = Math.min(step ?? (readOnly ? 0 : (entry ?? opened)), lastAt);

  const back = () => {
    setStep(null);
    setEntry(null);
    if (router.canGoBack()) router.back();
    else router.replace('/home');
  };

  const pushSilent = () => {
    if (readOnly || !spec) return;
    const d = flush();
    // Skip silent network pushes while offline or when outbox items are waiting; StepDraft preserves every edit locally.
    if (!onlineManager.isOnline() || outbox.waiting(farmId)) return;
    const items = toSend(d, spec);
    if (items.length === 0) return;
    const sig = JSON.stringify(items);
    if (lastPushedRef.current === sig) return;
    lastPushedRef.current = sig;
    submit.mutateAsync(items).catch(() => {
      if (lastPushedRef.current === sig) lastPushedRef.current = '';
    });
  };

  const goTo = (target: number, beforeMove?: () => void) => {
    const clamped = Math.max(0, Math.min(target, lastAt));
    if (clamped === at) return;
    setError(null);
    if (!readOnly) {
      beforeMove?.();
      // Remember whichever step the worker moved to once a draft exists (or when advancing into a later step).
      if (draft != null || clamped > at) setAt(clamped);
      pushSilent();
    }
    setStep(clamped);
  };

  const leaveOrBack = () => {
    if (at > 0) {
      goTo(at - 1);
      return;
    }
    if (!readOnly) pushSilent();
    back();
  };

  const submitAndHandIn = async (options?: { note?: string | null; beforeFlush?: () => void }) => {
    if (!spec) return;
    setError(null);
    setBusy(true);
    try {
      options?.beforeFlush?.();
      const d = flush();
      const items = toSend(d, spec);
      if (items.length > 0) {
        try {
          await submit.mutateAsync(items);
        } catch (err) {
          if (err instanceof ApiError && err.status >= 400 && err.status < 500) {
            let badEvidenceIndex: number | null = items.length === 1 ? items[0].index : null;
            if (badEvidenceIndex === null && items.length > 1) {
              for (const item of items) {
                try {
                  await submit.mutateAsync([item]);
                } catch (itemErr) {
                  if (
                    itemErr instanceof ApiError &&
                    itemErr.status >= 400 &&
                    itemErr.status < 500
                  ) {
                    badEvidenceIndex = item.index;
                    break;
                  }
                  throw itemErr;
                }
              }
            }
            if (badEvidenceIndex !== null) {
              const badStep = stepOfEvidence(badEvidenceIndex);
              if (badStep >= 0 && badStep <= lastAt) {
                if (draft != null) setAt(badStep);
                setStep(badStep);
                const label = stepLabel(badStep);
                const stepNum = badStep + 1;
                setError(t`Bước ${stepNum} (${label}) chưa hợp lệ. Kiểm tra lại rồi thử lại.`);
                return;
              }
            }
          }
          throw err;
        }
      }
      await handIn(options?.note ?? null);
      handedInRef.current = true;
      clear();
      back();
    } catch {
      setError(t`Chưa lưu được. Kiểm tra mạng rồi thử lại.`);
    } finally {
      setBusy(false);
    }
  };

  return {
    draft,
    at,
    busy,
    error,
    setError,
    setValue,
    setWhy,
    setAt,
    back,
    goTo,
    leaveOrBack,
    submitAndHandIn,
  };
}
