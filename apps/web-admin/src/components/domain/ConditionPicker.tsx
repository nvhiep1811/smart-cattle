import { useLingui } from '@lingui/react/macro';
import React, { useEffect, useId, useMemo, useRef, useState } from 'react';
import { createPortal } from 'react-dom';
import { ChevronDown, Plus, Square, SquareCheck, X } from 'lucide-react';
import { Tooltip } from '@/components/ui/Tooltip';
import { useHealthSigns } from '@/hooks/queries/tenant/useHealthCases';
import {
  addExtra,
  canTickWell,
  removeExtra,
  toggleSign,
  toggleWell,
  type Condition,
} from './condition';

const MAX_EXTRA = 5;

/** Whether `fixed` descendants are placed against this element rather than the viewport. */
const boxesFixed = (el: Element) => {
  const cs = getComputedStyle(el);
  return (
    cs.transform !== 'none' ||
    cs.filter !== 'none' ||
    (cs.backdropFilter ?? 'none') !== 'none' ||
    cs.perspective !== 'none' ||
    cs.contain.includes('paint') ||
    cs.contain.includes('layout')
  );
};

export interface ConditionPickerProps {
  value: Condition;
  onChange: (c: Condition) => void;
  wellLocked: boolean;
  invalid?: boolean;
  id?: string;
  onContagious?: () => void;
}

/**
 * Interactive Tình trạng picker matching ConditionRow's visual language:
 * closed shows green "Khoẻ", red first sign (+N), or "—"; opened renders a floating checklist with
 * Khoẻ (locked when feverish or signs are ticked), farm signs, and up to 5 custom "Khác" entries.
 */
export const ConditionPicker: React.FC<ConditionPickerProps> = ({
  value,
  onChange,
  wellLocked,
  invalid,
  id,
  onContagious,
}) => {
  const { t } = useLingui();
  const { data: signsData } = useHealthSigns();
  const signs = useMemo(() => signsData ?? [], [signsData]);
  const [open, setOpen] = useState(false);
  const [draft, setDraft] = useState('');
  const [at, setAt] = useState<{ top: number; right: number; maxHeight: number } | null>(null);
  const [host, setHost] = useState<HTMLElement | null>(null);
  const panelId = useId();
  const buttonRef = useRef<HTMLButtonElement>(null);
  const panelRef = useRef<HTMLDivElement>(null);

  const labelByCode = useMemo(() => new Map(signs.map((s) => [s.code, s.label])), [signs]);
  const selectedLabels = useMemo(
    () => [
      ...value.signs.map((code) => labelByCode.get(code) ?? code),
      ...value.extra.map((x) => t`Khác: “${x}”`),
    ],
    [value.signs, value.extra, labelByCode, t],
  );

  const openPanel = () => {
    const rect = buttonRef.current?.getBoundingClientRect();
    if (!rect) return;
    const dialog = buttonRef.current?.closest('dialog') ?? null;
    setHost(dialog);
    // Inside a native modal <dialog>, the popover must portal into the dialog so it stays in the top layer.
    // If the dialog creates a fixed containing block (backdrop-filter/transform), position inside its rect.
    const box = dialog && boxesFixed(dialog) ? dialog.getBoundingClientRect() : null;
    const boxTop = box?.top ?? 0;
    const boxBottom = box?.bottom ?? window.innerHeight;
    const boxRight = box?.right ?? window.innerWidth;
    const spaceBelow = boxBottom - rect.bottom - 12;
    const spaceAbove = rect.top - boxTop - 12;
    const preferHeight = 360;
    const flip = spaceBelow < 220 && spaceAbove > spaceBelow;
    const maxHeight = Math.max(140, Math.min(preferHeight, flip ? spaceAbove : spaceBelow));
    const top = flip
      ? Math.max(8, rect.top - boxTop - maxHeight - 6)
      : rect.bottom - boxTop + 6;
    setAt({
      top,
      right: Math.max(12, boxRight - rect.right),
      maxHeight,
    });
    setOpen(true);
  };

  useEffect(() => {
    if (!open) return;
    const close = () => setOpen(false);
    const onDown = (e: PointerEvent) => {
      const target = e.target as Node;
      if (!panelRef.current?.contains(target) && !buttonRef.current?.contains(target)) close();
    };
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') {
        e.preventDefault();
        e.stopPropagation();
        close();
        buttonRef.current?.focus();
      }
    };
    const onScroll = (e: Event) => {
      const target = e.target as Node | null;
      if (target && panelRef.current?.contains(target)) return;
      close();
    };
    document.addEventListener('pointerdown', onDown);
    document.addEventListener('keydown', onKey, true);
    window.addEventListener('scroll', onScroll, true);
    window.addEventListener('resize', close);
    return () => {
      document.removeEventListener('pointerdown', onDown);
      document.removeEventListener('keydown', onKey, true);
      window.removeEventListener('scroll', onScroll, true);
      window.removeEventListener('resize', close);
    };
  }, [open]);

  const hasSigns = !canTickWell(value);
  const wellDisabled = wellLocked || hasSigns;
  const wellLockTip = wellLocked
    ? t`Đang sốt, không chọn Khoẻ được`
    : hasSigns
      ? t`Bỏ dấu hiệu trước`
      : null;

  const commitExtra = () => {
    const next = addExtra(value, draft, MAX_EXTRA);
    if (next !== value) {
      onChange(next);
      setDraft('');
    }
  };

  const extraCount = selectedLabels.length - 1;
  const firstLabel = selectedLabels[0] ?? '';

  const wellButton = (
    <button
      type="button"
      role="checkbox"
      aria-checked={value.well}
      disabled={wellDisabled}
      onClick={() => {
        if (wellDisabled) return;
        onChange(toggleWell(value));
      }}
      className={`flex min-h-9 w-full cursor-pointer items-center gap-2.5 rounded-[10px] border-0 bg-transparent px-3 py-1.5 text-left text-[14px] font-semibold hover:bg-surface-sunken disabled:cursor-not-allowed disabled:opacity-45 ${
        value.well ? 'text-brand-ink' : 'text-ink'
      }`}
    >
      {value.well ? (
        <SquareCheck className="h-4 w-4 shrink-0 text-brand-ink" aria-hidden />
      ) : (
        <Square className="h-4 w-4 shrink-0 text-ink-muted" aria-hidden />
      )}
      <span className="flex-1">{t`Khoẻ`}</span>
    </button>
  );

  return (
    <>
      <button
        ref={buttonRef}
        id={id}
        type="button"
        aria-expanded={open}
        aria-controls={panelId}
        aria-haspopup="dialog"
        aria-invalid={invalid || undefined}
        onClick={() => (open ? setOpen(false) : openPanel())}
        className={`flex h-9 w-full min-w-0 cursor-pointer items-center justify-between gap-1.5 rounded-lg border bg-surface px-2.5 text-left text-[13.5px] transition-colors hover:bg-surface-sunken focus-visible:outline-2 focus-visible:outline-focus ${
          invalid ? 'border-danger ring-1 ring-danger/30' : 'border-line-strong'
        }`}
      >
        <span className="flex min-w-0 flex-1 items-center gap-1.5">
          {value.well ? (
            <>
              <span className="h-2 w-2 shrink-0 rounded-full bg-brand" aria-hidden />
              <span className="truncate font-semibold text-brand-ink">{t`Khoẻ`}</span>
            </>
          ) : selectedLabels.length > 0 ? (
            <>
              <span className="h-2 w-2 shrink-0 rounded-full bg-danger" aria-hidden />
              <span className="truncate font-semibold text-danger">{firstLabel}</span>
              {extraCount > 0 && (
                <span className="shrink-0 text-[12px] font-semibold text-danger tabular-nums">
                  +{extraCount}
                </span>
              )}
            </>
          ) : (
            <span className="text-ink-muted">—</span>
          )}
        </span>
        <ChevronDown
          className={`h-3.5 w-3.5 shrink-0 text-ink-muted transition-transform ${open ? 'rotate-180' : ''}`}
          aria-hidden
        />
      </button>

      {open &&
        at &&
        createPortal(
          <div
            ref={panelRef}
            id={panelId}
            role="dialog"
            aria-label={t`Chọn tình trạng`}
            style={{ top: at.top, right: at.right, maxHeight: at.maxHeight }}
            className="fixed z-50 flex w-[290px] flex-col rounded-2xl border border-line bg-surface/97 p-1.5 shadow-[0_18px_48px_-14px_rgba(16,24,40,.35)] backdrop-blur-2xl"
          >
            <div className="flex flex-col overflow-y-auto">
              {wellLockTip ? (
                <Tooltip label={wellLockTip} side="top">
                  <span className="w-full">{wellButton}</span>
                </Tooltip>
              ) : (
                wellButton
              )}

              <div className="my-1 h-px bg-line" role="separator" />

              {signs.map((sign) => {
                const ticked = value.signs.includes(sign.code);
                return (
                  <button
                    key={sign.code}
                    type="button"
                    role="checkbox"
                    aria-checked={ticked}
                    onClick={() => {
                      const next = toggleSign(value, sign.code);
                      onChange(next);
                      if (!ticked && sign.contagious) onContagious?.();
                    }}
                    className={`flex min-h-9 w-full cursor-pointer items-center gap-2.5 rounded-[10px] border-0 bg-transparent px-3 py-1.5 text-left text-[13.5px] font-medium hover:bg-surface-sunken ${
                      ticked ? 'font-semibold text-danger' : 'text-ink'
                    }`}
                  >
                    {ticked ? (
                      <SquareCheck className="h-4 w-4 shrink-0 text-danger" aria-hidden />
                    ) : (
                      <Square className="h-4 w-4 shrink-0 text-ink-muted" aria-hidden />
                    )}
                    <span className="min-w-0 flex-1 truncate">{sign.label}</span>
                    {sign.contagious && (
                      <span className="shrink-0 text-[11.5px] font-semibold text-danger">
                        {t`Dễ lây`}
                      </span>
                    )}
                  </button>
                );
              })}

              <div className="my-1 h-px bg-line" role="separator" />

              <div className="flex flex-col gap-1.5 px-2 py-1.5">
                <span className="text-[12px] font-semibold text-ink-muted">{t`Khác`}</span>
                {value.extra.length > 0 && (
                  <ul className="m-0 flex list-none flex-col gap-1 p-0">
                    {value.extra.map((item) => (
                      <li
                        key={item}
                        className="flex items-center justify-between gap-2 text-[13px] font-semibold text-danger"
                      >
                        <span className="min-w-0 truncate">{item}</span>
                        <Tooltip label={t`Bỏ dấu hiệu này`}>
                          <button
                            type="button"
                            aria-label={t`Bỏ ${item}`}
                            onClick={() => onChange(removeExtra(value, item))}
                            className="inline-flex h-6 w-6 shrink-0 cursor-pointer items-center justify-center rounded-md border-0 bg-transparent text-ink-muted hover:bg-surface-sunken hover:text-ink"
                          >
                            <X className="h-3.5 w-3.5" aria-hidden />
                          </button>
                        </Tooltip>
                      </li>
                    ))}
                  </ul>
                )}
                {value.extra.length < MAX_EXTRA && (
                  <div className="flex items-center gap-1.5">
                    <input
                      type="text"
                      value={draft}
                      maxLength={60}
                      onChange={(e) => setDraft(e.target.value)}
                      onKeyDown={(e) => {
                        if (e.key === 'Enter') {
                          e.preventDefault();
                          commitExtra();
                        }
                      }}
                      placeholder={t`Nhập dấu hiệu khác`}
                      aria-label={t`Dấu hiệu khác`}
                      className="h-8 min-w-0 flex-1 rounded-lg border border-line-strong bg-surface px-2.5 text-[13px] text-ink outline-none placeholder:text-ink-placeholder focus:border-focus"
                    />
                    <Tooltip label={t`Thêm dấu hiệu`}>
                      <button
                        type="button"
                        disabled={!draft.trim()}
                        aria-label={t`Thêm dấu hiệu khác`}
                        onClick={commitExtra}
                        className="inline-flex h-8 w-8 shrink-0 cursor-pointer items-center justify-center rounded-lg border-0 bg-surface-sunken text-ink hover:bg-line disabled:cursor-not-allowed disabled:opacity-40"
                      >
                        <Plus className="h-4 w-4" aria-hidden />
                      </button>
                    </Tooltip>
                  </div>
                )}
              </div>
            </div>
          </div>,
          host ?? document.body,
        )}
    </>
  );
};
