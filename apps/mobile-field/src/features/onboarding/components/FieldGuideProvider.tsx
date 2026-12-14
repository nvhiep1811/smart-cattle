import { useLingui } from '@lingui/react/macro';
import { router, usePathname, type Href } from 'expo-router';
import { useCallback, useEffect, useMemo, useState, type ReactNode } from 'react';
import { GuideOverlay, GuideRegistryProvider, PickerSheet } from '@/components';
import { useProfile } from '@/features/auth';
import { kvStorage } from '@/sync';
import { FieldGuideContext, type FieldGuideApi } from '../hooks/useFieldGuide';
import { fieldGuideKey, screenGuideFor, TOUR, type FieldGuideStep } from '../utils/fieldGuideSteps';

type Run = { kind: 'tour' | 'screen'; steps: FieldGuideStep[] };

/** Lets the help sheet slide away before the guide dims the screen. */
const AFTER_SHEET_MS = 320;
/** Lets Việc hôm nay draw its arc and list before the first-run walk points at them. */
const FIRST_RUN_DELAY_MS = 1200;

/**
 * The worker's guides, game-style: the first visit to Việc hôm nay walks the app's main buttons once per account
 * (skippable, since workers often open the app mid-job), and the app bar's "?" replays it or explains the screen in
 * front. Must wrap the app bar, the tab bar and the screens so every control can register itself.
 */
export function FieldGuideProvider({ children }: { children: ReactNode }) {
  const { t } = useLingui();
  const { userId } = useProfile();
  const pathname = usePathname();
  const [run, setRun] = useState<Run | null>(null);
  const [index, setIndex] = useState(0);
  const [helpOpen, setHelpOpen] = useState(false);
  const [seen, setSeen] = useState<boolean | null>(null);

  useEffect(() => {
    let alive = true;
    void Promise.resolve(kvStorage.getItem(fieldGuideKey(userId)))
      .then((v) => alive && setSeen(v === '1'))
      // An unreadable flag never traps a worker in a walk: treat it as seen.
      .catch(() => alive && setSeen(true));
    return () => {
      alive = false;
    };
  }, [userId]);

  useEffect(() => {
    if (seen !== false || run || pathname !== '/home') return;
    const id = setTimeout(() => {
      setIndex(0);
      setRun({ kind: 'tour', steps: TOUR });
    }, FIRST_RUN_DELAY_MS);
    return () => clearTimeout(id);
  }, [seen, run, pathname]);

  const step = run ? run.steps[index] : null;
  // A stop that needs another screen opens it first.
  useEffect(() => {
    if (step?.route && pathname !== step.route) router.navigate(step.route as Href);
  }, [step, pathname]);

  const close = useCallback(() => {
    if (run?.kind === 'tour') {
      setSeen(true);
      void Promise.resolve(kvStorage.setItem(fieldGuideKey(userId), '1')).catch(() => undefined);
    }
    setRun(null);
  }, [run, userId]);

  const screenSteps = screenGuideFor(pathname);
  const start = useCallback((next: Run) => {
    setTimeout(() => {
      setIndex(0);
      setRun(next);
    }, AFTER_SHEET_MS);
  }, []);

  const api = useMemo<FieldGuideApi>(() => ({ openHelp: () => setHelpOpen(true) }), []);

  return (
    <FieldGuideContext.Provider value={api}>
      <GuideRegistryProvider>
        {children}
        {run && step ? (
          <GuideOverlay
            step={{ target: step.target, title: t(step.title), body: t(step.body) }}
            stepKey={`${run.kind}:${index}`}
            index={index}
            total={run.steps.length}
            lastLabel={run.kind === 'tour' ? t`Bắt đầu làm việc` : t`Xong`}
            onNext={() => (index + 1 >= run.steps.length ? close() : setIndex(index + 1))}
            onBack={() => setIndex(Math.max(0, index - 1))}
            onClose={close}
          />
        ) : null}
        <PickerSheet
          open={helpOpen}
          title={t`Hướng dẫn sử dụng`}
          selected={null}
          options={[
            { key: 'tour', title: t`Dạo một vòng`, sub: t`Các nút chính của ứng dụng` },
            {
              key: 'screen',
              title: t`Hướng dẫn màn này`,
              sub: screenSteps ? undefined : t`Màn này chưa có hướng dẫn riêng`,
              disabled: !screenSteps,
            },
          ]}
          onPick={(key) => {
            if (key === 'tour') start({ kind: 'tour', steps: TOUR });
            else if (screenSteps) start({ kind: 'screen', steps: screenSteps });
          }}
          onClose={() => setHelpOpen(false)}
        />
      </GuideRegistryProvider>
    </FieldGuideContext.Provider>
  );
}
