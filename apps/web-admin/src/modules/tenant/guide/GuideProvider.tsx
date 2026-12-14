import { useLingui } from '@lingui/react/macro';
import React, { useCallback, useEffect, useLayoutEffect, useMemo, useRef, useState } from 'react';
import { ArrowLeft, ArrowRight, X } from 'lucide-react';
import { useLocation, useNavigate } from 'react-router-dom';
import { Button } from '@/components/ui/Button';
import { useAuth } from '@/hooks/useAuth';
import { GuideContext, type GuideApi } from './guideContext';
import { guideDoneKey, labelScore, placeCard, sameBox, unionBox, type Box } from './guideLayout';
import { guideFor, TOUR, TOUR_END, type GuideStep } from './guideSteps';

type Run = { kind: 'tour' | 'page'; steps: GuideStep[]; forced: boolean };

const CARD_W = 340;
/** How long a stop waits for its control to appear (a page still loading) before it shows the card alone. */
const WAIT_MS = 3000;
/** How often a stop looks again for a control it has not found yet. */
const LOOK_MS = 150;
const PAD = 6;
const DIM = 'rgba(8,14,11,.6)';
const CONTROLS = 'button, a, [role=tab], summary, input, textarea';

const doneBefore = (userId: string) => {
  try {
    return window.localStorage.getItem(guideDoneKey(userId)) === '1';
  } catch {
    return true; // storage blocked: never trap the owner in a tour it cannot remember finishing
  }
};

const markDone = (userId: string) => {
  try {
    window.localStorage.setItem(guideDoneKey(userId), '1');
  } catch {
    /* storage blocked: the tour simply offers itself again next time */
  }
};

/** A lit control; `menu` is the closed ⋯ drop-down it lives in, which the stop opens to show it. */
interface Hit {
  el: HTMLElement;
  menu: HTMLDetailsElement | null;
}

const inView = (r: DOMRect) =>
  r.bottom > 0 && r.right > 0 && r.top < window.innerHeight && r.left < window.innerWidth;

/**
 * The owner can really see the control: it has a size, is not transparent or hidden, and nothing covers its centre.
 * A control below the fold counts until the stop has scrolled to it once.
 */
function isShown(el: HTMLElement, allowOffscreen: boolean): boolean {
  const r = el.getBoundingClientRect();
  if (r.width < 2 || r.height < 2) return false;
  if (
    typeof el.checkVisibility === 'function' &&
    !el.checkVisibility({ opacityProperty: true, visibilityProperty: true })
  )
    return false;
  if (!inView(r)) return allowOffscreen;
  const top = document
    .elementsFromPoint(r.left + r.width / 2, r.top + r.height / 2)
    .find((n) => !n.closest('[data-guide-layer]'));
  return !!top && (top === el || el.contains(top));
}

/** The closed drop-down hiding the control, when its trigger is on screen and can be opened for the stop. */
function closedMenuOf(el: HTMLElement): HTMLDetailsElement | null {
  const menu = el.closest('details');
  if (!menu || menu.open || el.closest('summary')) return null;
  const trigger = menu.querySelector<HTMLElement>(':scope > summary');
  return trigger && isShown(trigger, true) ? menu : null;
}

/**
 * The control in the scope whose name best answers the label (same words first, then a name that starts so), among
 * the ones the owner can see or reach by opening a ⋯ menu. A visible control beats one inside a menu.
 */
function findControl(scope: 'nav' | 'header' | 'main', label: string): Hit | null {
  let best: Hit | null = null;
  let bestRank = 0;
  const all = document.querySelectorAll<HTMLElement>(
    `${scope === 'nav' ? 'aside nav' : scope} :is(${CONTROLS})`,
  );
  for (const el of Array.from(all)) {
    if (el.closest('[data-guide-layer]')) continue;
    const name =
      el.getAttribute('aria-label') || el.getAttribute('placeholder') || el.textContent || '';
    const score = labelScore(name, label);
    if (score === 0 || score * 2 + 1 <= bestRank) continue;
    const shown = isShown(el, true);
    const menu = shown ? null : closedMenuOf(el);
    if (!shown && !menu) continue;
    const rank = score * 2 + (shown ? 1 : 0);
    if (rank > bestRank) {
      best = { el, menu };
      bestRank = rank;
      if (rank === 5) break;
    }
  }
  return best;
}

const boxOf = (el: HTMLElement): Box => {
  const r = el.getBoundingClientRect();
  return { top: r.top, left: r.left, width: r.width, height: r.height };
};

/**
 * The guides of the farm portal, game-style: the screen dims, one control stays lit with a short card beside it,
 * and "Tiếp" walks on, opening the pages it needs. The first sign-in of an account walks the whole portal and cannot
 * be closed until the end; afterwards the header's help button replays it or explains the page in front.
 */
export const GuideProvider: React.FC<{ children: React.ReactNode }> = ({ children }) => {
  const { user } = useAuth();
  const { pathname } = useLocation();
  const navigate = useNavigate();
  const [run, setRun] = useState<Run | null>(null);
  const [index, setIndex] = useState(0);

  const pageSteps = guideFor(pathname);
  const startTour = useCallback(() => {
    setIndex(0);
    setRun({ kind: 'tour', steps: TOUR, forced: false });
  }, []);
  const startPage = useCallback(() => {
    const steps = guideFor(window.location.pathname);
    if (!steps) return;
    setIndex(0);
    setRun({ kind: 'page', steps, forced: false });
  }, []);

  // The first visit of this account on this browser: the whole tour, no way out but through.
  const userId = user?.id ?? null;
  useEffect(() => {
    if (!userId || doneBefore(userId)) return;
    const id = window.setTimeout(() => {
      setIndex(0);
      setRun({ kind: 'tour', steps: TOUR, forced: true });
    }, 900);
    return () => window.clearTimeout(id);
  }, [userId]);

  const finish = useCallback(() => {
    if (run?.kind === 'tour' && userId) markDone(userId);
    if (run?.kind === 'tour' && run.forced) navigate(TOUR_END);
    setRun(null);
  }, [run, userId, navigate]);

  const api = useMemo<GuideApi>(
    () => ({ startTour, startPage, hasPageGuide: pageSteps !== null }),
    [startTour, startPage, pageSteps],
  );

  return (
    <GuideContext.Provider value={api}>
      {children}
      {run && (
        <GuideLayer
          run={run}
          index={index}
          onIndex={setIndex}
          onClose={() => setRun(null)}
          onFinish={finish}
        />
      )}
    </GuideContext.Provider>
  );
};

const GuideLayer: React.FC<{
  run: Run;
  index: number;
  onIndex: (i: number) => void;
  onClose: () => void;
  onFinish: () => void;
}> = ({ run, index, onIndex, onClose, onFinish }) => {
  const { t } = useLingui();
  const { pathname } = useLocation();
  const navigate = useNavigate();
  const step = run.steps[index];
  const last = index === run.steps.length - 1;
  // The lit control, tagged with its stop so a new stop starts dark without resetting state in an effect.
  const [found, setFound] = useState<{ step: GuideStep; box: Box | null } | null>(null);
  const box = found?.step === step ? found.box : null;
  const [cardH, setCardH] = useState(190);
  const [view, setView] = useState({ width: window.innerWidth, height: window.innerHeight });
  const card = useRef<HTMLDivElement>(null);

  // Open the stop's page, then keep finding its control: pages load late and boards shift as they fill in.
  useEffect(() => {
    if (step.route && step.route !== pathname.replace(/\/+$/, '')) navigate(step.route);
  }, [step, pathname, navigate]);

  // Stick to the control itself every frame: found again if the page re-renders it, followed when the board scrolls
  // or shifts, and its ⋯ menu held open while the stop lasts.
  useEffect(() => {
    if (!step.target) return;
    const label = t(step.target.label);
    const scope = step.target.scope;
    const began = performance.now();
    let hit: Hit | null = null;
    let opened: HTMLDetailsElement | null = null;
    let lookedAt = -Infinity;
    let scrolled = false;
    let raf = 0;
    const show = (b: Box | null) =>
      setFound((prev) => (prev?.step === step && sameBox(prev.box, b) ? prev : { step, box: b }));
    const frame = (now: number) => {
      raf = window.requestAnimationFrame(frame);
      if (hit?.menu && !hit.menu.open && hit.el.isConnected) hit.menu.open = true; // closed by a stray press
      if (hit && !(hit.el.isConnected && isShown(hit.el, !scrolled))) hit = null;
      if (!hit && now - lookedAt > LOOK_MS) {
        lookedAt = now;
        hit = findControl(scope, label);
        if (hit?.menu) {
          if (opened && opened !== hit.menu) opened.open = false;
          hit.menu.open = true;
          opened = hit.menu;
        }
      }
      if (!hit) {
        if (now - began > WAIT_MS) show(null);
        return;
      }
      if (!inView(hit.el.getBoundingClientRect())) {
        if (!scrolled) {
          scrolled = true;
          hit.el.scrollIntoView({ block: 'center', inline: 'nearest' });
        }
        return;
      }
      const trigger = hit.menu?.querySelector<HTMLElement>(':scope > summary');
      show(trigger ? unionBox(boxOf(hit.el), boxOf(trigger)) : boxOf(hit.el));
    };
    raf = window.requestAnimationFrame(frame);
    return () => {
      window.cancelAnimationFrame(raf);
      if (opened) opened.open = false;
    };
  }, [step, t]);

  useEffect(() => {
    const onResize = () => setView({ width: window.innerWidth, height: window.innerHeight });
    window.addEventListener('resize', onResize);
    return () => window.removeEventListener('resize', onResize);
  }, []);

  useLayoutEffect(() => {
    if (card.current) setCardH(card.current.offsetHeight);
  }, [step, box]);

  // Focus "Tiếp" once the card shows: a hidden card cannot take focus while its stop still looks for the control.
  const searching = !!step.target && found?.step !== step;
  useEffect(() => {
    if (searching) return;
    card.current?.querySelector<HTMLElement>('[data-guide-next]')?.focus({ preventScroll: true });
  }, [index, searching]);

  const go = useCallback(
    (to: number) => (to >= run.steps.length ? onFinish() : onIndex(Math.max(0, to))),
    [run.steps.length, onFinish, onIndex],
  );

  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape' && !run.forced) {
        e.preventDefault();
        onClose();
      } else if (e.key === 'ArrowRight') {
        e.preventDefault();
        go(index + 1);
      } else if (e.key === 'ArrowLeft' && index > 0) {
        e.preventDefault();
        go(index - 1);
      }
    };
    window.addEventListener('keydown', onKey, true);
    return () => window.removeEventListener('keydown', onKey, true);
  }, [go, index, onClose, run.forced]);

  const lit = box
    ? {
        top: box.top - PAD,
        left: box.left - PAD,
        width: box.width + PAD * 2,
        height: box.height + PAD * 2,
      }
    : null;
  const at = placeCard(lit, view, { width: Math.min(CARD_W, view.width - 32), height: cardH });
  const titleId = 'guide-step-title';
  const stepNo = index + 1;
  const total = run.steps.length;

  return (
    <div data-guide-layer className="fixed inset-0 z-[100]" role="presentation">
      {/* The dim: one lit window cut by a giant shadow around it, or a plain veil when nothing is lit. */}
      {lit ? (
        <div
          aria-hidden
          className="pointer-events-none absolute rounded-[12px]"
          style={{ ...lit, boxShadow: `0 0 0 2px rgba(255,255,255,.9), 0 0 0 9999px ${DIM}` }}
        />
      ) : (
        <div aria-hidden className="absolute inset-0" style={{ background: DIM }} />
      )}
      {/* Clicks never reach the page under a tour: it shows the way, it does not act. */}
      <div className="absolute inset-0" />
      <div
        ref={card}
        role="dialog"
        aria-modal="true"
        aria-labelledby={titleId}
        className={`absolute flex flex-col gap-3 rounded-[12px] border border-line bg-surface p-5 text-ink shadow-[0_24px_60px_-18px_rgba(0,0,0,.45)] ${searching ? 'invisible' : ''}`}
        style={{ top: at.top, left: at.left, width: Math.min(CARD_W, view.width - 32) }}
      >
        <div className="flex items-center gap-3">
          <div
            className="h-1 flex-1 overflow-hidden rounded-full bg-surface-sunken"
            role="progressbar"
            aria-valuemin={1}
            aria-valuemax={run.steps.length}
            aria-valuenow={index + 1}
            aria-label={t`Bước ${stepNo} trên ${total}`}
          >
            <div
              className="h-full rounded-full bg-brand transition-[width] duration-300"
              style={{ width: `${((index + 1) / run.steps.length) * 100}%` }}
            />
          </div>
          <span className="shrink-0 text-xs font-semibold tabular-nums text-ink-muted">
            {index + 1}/{run.steps.length}
          </span>
          {!run.forced && (
            <button
              type="button"
              onClick={onClose}
              aria-label={t`Đóng hướng dẫn`}
              className="-mr-2 flex h-8 w-8 shrink-0 cursor-pointer items-center justify-center rounded-[8px] border-0 bg-transparent text-ink-muted hover:bg-surface-sunken hover:text-ink focus-visible:outline-2 focus-visible:outline-focus"
            >
              <X className="h-4 w-4" aria-hidden />
            </button>
          )}
        </div>
        <div className="flex flex-col gap-1">
          <h2 id={titleId} className="m-0 text-[17px] font-bold leading-snug text-ink">
            {t(step.title)}
          </h2>
          <p className="m-0 text-sm leading-relaxed text-ink-muted">{t(step.body)}</p>
        </div>
        <div className="mt-1 flex items-center justify-end gap-2">
          {index > 0 && (
            <Button
              variant="secondary"
              size="compact"
              onClick={() => go(index - 1)}
              icon={<ArrowLeft className="h-4 w-4" aria-hidden />}
            >
              {t`Quay lại`}
            </Button>
          )}
          <Button data-guide-next variant="brand" size="compact" onClick={() => go(index + 1)}>
            {last ? (run.kind === 'tour' ? t`Bắt đầu dùng` : t`Xong`) : t`Tiếp`}
            {!last && <ArrowRight className="h-4 w-4" aria-hidden />}
          </Button>
        </div>
      </div>
    </div>
  );
};
