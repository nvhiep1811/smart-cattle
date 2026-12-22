import { useLingui } from '@lingui/react/macro';
import { t } from '@lingui/core/macro';
import React, { useEffect, useId, useRef, useState } from 'react';
import { ArrowUp, Loader2, MessageCircle, Plus, WandSparkles } from 'lucide-react';
import type { SendMode } from '@/hooks/queries/tenant/useAgent';
import { menuItemClass, menuPanelClass } from '@/components/ui/classes';
import { useDetailsDismiss } from '@/components/ui/useDetailsDismiss';
import { initials } from '@/modules/tenant/staff/staffLabels';

export interface Person {
  id: string;
  name: string;
  code?: string | null;
}

export interface Suggestion {
  mode: SendMode;
  text: string;
  label?: string;
  /** People written as "@Name" in the text. */
  mentions?: Person[];
}

/** Lower-case without Vietnamese marks, so "mai" finds "Lê Thị Mai". */
const fold = (s: string) =>
  s
    .normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '')
    .replace(/đ/g, 'd')
    .replace(/Đ/g, 'D')
    .toLowerCase();

/** The "@…" being typed right before the caret, if any. */
const mentionAt = (text: string, caret: number) => {
  const m = /(?:^|\s)@([^@\n]{0,30})$/.exec(text.slice(0, caret));
  return m ? { query: m[1], start: caret - m[1].length - 1 } : null;
};

const MODES: { mode: SendMode; label: string; icon: typeof MessageCircle; hint: string }[] = [
  {
    mode: 'ask',
    get label() {
      return t`Hỏi`;
    },
    icon: MessageCircle,
    get hint() {
      return t`Tra cứu dữ liệu của trại.`;
    },
  },
  {
    mode: 'act',
    get label() {
      return t`Nhờ làm`;
    },
    icon: WandSparkles,
    get hint() {
      return t`Chỉ thực hiện sau khi bạn xác nhận.`;
    },
  },
];

/**
 * The box under the chat: "+" (ready-made requests), the question, "Hỏi" / "Nhờ làm", and send. Enter sends,
 * Shift+Enter breaks the line.
 */
export const Composer: React.FC<{
  value: string;
  onChange: (value: string) => void;
  mode: SendMode;
  onMode: (mode: SendMode) => void;
  onSend: () => void;
  busy: boolean;
  suggestions: Suggestion[];
  /** The farm's people, offered after "@". */
  people: Person[];
  onMention: (person: Person) => void;
  /** Focus the field when this changes (a suggestion was picked, a conversation opened). */
  focusKey?: unknown;
}> = ({
  value,
  onChange,
  mode,
  onMode,
  onSend,
  busy,
  suggestions,
  people,
  onMention,
  focusKey,
}) => {
  const { t } = useLingui();
  const modeHintId = useId();
  const modeHint = MODES.find((option) => option.mode === mode)?.hint;
  const field = useRef<HTMLTextAreaElement>(null);
  const [typing, setTyping] = useState<{ query: string; start: number } | null>(null);
  const [active, setActive] = useState(0);
  // A name already completed ("@Lê Thị Mai ") is done, not a new search.
  const done =
    !!typing &&
    /\s$/.test(typing.query) &&
    people.some((p) => fold(p.name) === fold(typing.query.trim()));
  const found =
    typing && !done
      ? people
          .filter(
            (p) =>
              fold(p.name).includes(fold(typing.query.trim())) ||
              (p.code && fold(p.code).includes(fold(typing.query.trim()))),
          )
          .slice(0, 6)
      : [];
  const listing = found.length > 0;
  const track = (el: HTMLTextAreaElement) => {
    setTyping(mentionAt(el.value, el.selectionStart));
    setActive(0);
  };
  const pickPerson = (p: Person) => {
    if (!typing) return;
    const end = typing.start + 1 + typing.query.length;
    const next = `${value.slice(0, typing.start)}@${p.name} ${value.slice(end)}`;
    onMention(p);
    onChange(next);
    setTyping(null);
    const caret = typing.start + p.name.length + 2;
    requestAnimationFrame(() => field.current?.setSelectionRange(caret, caret));
  };
  const { ref: menuRef, open: menuOpen, close: closeMenu, onToggle } = useDetailsDismiss();

  // Grows with the text up to six lines.
  useEffect(() => {
    const el = field.current;
    if (!el) return;
    const resize = () => {
      el.style.height = 'auto';
      el.style.height = `${Math.min(el.scrollHeight, 156)}px`;
    };
    resize();
    window.addEventListener('resize', resize);
    return () => window.removeEventListener('resize', resize);
  }, [value, mode]);
  useEffect(() => field.current?.focus(), [focusKey]);

  const ready = value.trim().length > 0 && !busy;
  return (
    <form
      onSubmit={(e) => {
        e.preventDefault();
        if (ready) onSend();
      }}
      className="relative grid grid-cols-[auto_minmax(0,1fr)_auto_auto] items-end gap-2 rounded-2xl bg-surface/85 backdrop-blur-xl p-2 ring-1 ring-inset ring-white/80 shadow-[inset_0_1px_0_rgba(255,255,255,.9),0_12px_36px_-16px_rgba(15,23,42,.2)] focus-within:ring-2 focus-within:ring-brand dark:bg-white/[.07] dark:ring-white/15 dark:shadow-[inset_0_1px_0_rgba(255,255,255,.08),0_12px_36px_-16px_rgba(0,0,0,.6)]"
    >
      <details ref={menuRef} onToggle={onToggle} className="relative">
        <summary
          aria-label={t`Yêu cầu mẫu`}
          title={t`Yêu cầu mẫu`}
          className="inline-flex h-10 w-10 cursor-pointer list-none items-center justify-center rounded-[10px] text-ink-muted hover:bg-surface-sunken hover:text-ink [&::-webkit-details-marker]:hidden"
        >
          <Plus className="h-5 w-5" aria-hidden />
        </summary>
        {menuOpen && (
          <div
            role="menu"
            className={`${menuPanelClass} top-auto! bottom-[calc(100%+8px)] left-0 w-[min(440px,calc(100vw-48px))]`}
          >
            {suggestions.map((s) => (
              <button
                key={s.text}
                type="button"
                role="menuitem"
                className={`${menuItemClass} h-auto! min-h-10 items-start py-2.5 text-ink whitespace-normal!`}
                onClick={() => {
                  onMode(s.mode);
                  s.mentions?.forEach(onMention);
                  onChange(s.text);
                  closeMenu();
                  field.current?.focus();
                }}
              >
                {s.mode === 'ask' ? (
                  <MessageCircle className="mt-0.5 h-4 w-4 shrink-0 text-ink-muted" aria-hidden />
                ) : (
                  <WandSparkles className="mt-0.5 h-4 w-4 shrink-0 text-ink-muted" aria-hidden />
                )}
                <span className="whitespace-normal">{s.label ?? s.text}</span>
              </button>
            ))}
          </div>
        )}
      </details>
      {listing && (
        <ul
          id="assistant-people"
          role="listbox"
          aria-label={t`Chọn người`}
          className={`${menuPanelClass} top-auto! bottom-[calc(100%+8px)] left-12 m-0 w-[280px] list-none`}
        >
          {found.map((p, i) => (
            <li key={p.id} role="option" aria-selected={i === active}>
              <button
                type="button"
                tabIndex={-1}
                onMouseDown={(e) => e.preventDefault()}
                onClick={() => pickPerson(p)}
                className={`${menuItemClass} text-ink ${i === active ? 'bg-surface-sunken' : ''}`}
              >
                <span
                  aria-hidden
                  className="inline-flex h-7 w-7 shrink-0 items-center justify-center rounded-full bg-[color-mix(in_srgb,var(--color-brand)_12%,var(--color-surface))] text-[11px] font-extrabold text-brand-ink"
                >
                  {initials(p.name)}
                </span>
                <span className="truncate">{p.name}</span>
                {p.code && (
                  <span className="ml-auto shrink-0 text-sm text-ink-muted">{p.code}</span>
                )}
              </button>
            </li>
          ))}
        </ul>
      )}
      <textarea
        ref={field}
        rows={1}
        value={value}
        maxLength={2000}
        aria-label={t`Câu hỏi cho trợ lý`}
        aria-describedby={modeHintId}
        placeholder={mode === 'ask' ? t`Nhập câu hỏi` : t`Nhập yêu cầu, gõ @ để chọn người`}
        role="combobox"
        aria-expanded={listing}
        aria-controls="assistant-people"
        aria-autocomplete="list"
        onChange={(e) => {
          onChange(e.target.value);
          track(e.target);
        }}
        onSelect={(e) => track(e.currentTarget)}
        onBlur={() =>
          window.setTimeout(() => {
            if (document.activeElement !== field.current) setTyping(null);
          }, 120)
        }
        onKeyDown={(e) => {
          if (listing) {
            if (e.key === 'ArrowDown' || e.key === 'ArrowUp') {
              e.preventDefault();
              setActive((i) => (i + (e.key === 'ArrowDown' ? 1 : found.length - 1)) % found.length);
              return;
            }
            if ((e.key === 'Enter' || e.key === 'Tab') && !e.nativeEvent.isComposing) {
              e.preventDefault();
              pickPerson(found[active] ?? found[0]);
              return;
            }
            if (e.key === 'Escape') {
              e.preventDefault();
              setTyping(null);
              return;
            }
          }
          if (e.key === 'Enter' && !e.shiftKey && !e.nativeEvent.isComposing) {
            e.preventDefault();
            if (ready) onSend();
          }
        }}
        className="col-span-3 min-h-10 min-w-0 resize-none sm:col-span-1 border-0 bg-transparent px-1 py-2 text-[15px] leading-6 text-ink outline-none placeholder:text-ink-muted"
      />
      <div
        role="radiogroup"
        aria-label={t`Chế độ`}
        className="col-span-3 flex h-10 items-center justify-self-start rounded-xl sm:col-span-1 bg-surface-sunken/80 backdrop-blur-sm p-0.5 ring-1 ring-inset ring-black/[0.04] dark:bg-black/30 dark:ring-white/10"
      >
        {MODES.map((m) => {
          const on = m.mode === mode;
          const Icon = m.icon;
          return (
            <button
              key={m.mode}
              type="button"
              role="radio"
              aria-checked={on}
              title={m.hint}
              onClick={() => onMode(m.mode)}
              className={`inline-flex h-9 cursor-pointer items-center gap-1.5 rounded-[9px] border-0 px-3 text-[14px] font-semibold transition-all ${
                on
                  ? 'bg-surface text-ink shadow-[0_1px_2px_rgba(0,0,0,.08),0_0_0_1px_var(--color-line)] dark:bg-white/16 dark:text-white dark:shadow-[inset_0_1px_0_rgba(255,255,255,.2)]'
                  : 'bg-transparent text-ink-muted hover:text-ink dark:text-white/60 dark:hover:text-white'
              }`}
            >
              <Icon className="h-4 w-4" aria-hidden />
              {m.label}
            </button>
          );
        })}
      </div>
      <button
        type="submit"
        disabled={!ready}
        aria-label={t`Gửi`}
        className="inline-flex h-10 w-10 shrink-0 cursor-pointer items-center justify-center rounded-[10px] border-0 bg-brand text-white hover:bg-brand-hover disabled:cursor-default disabled:bg-surface-sunken disabled:text-ink-muted"
      >
        {busy ? (
          <Loader2 className="h-[18px] w-[18px] animate-spin" aria-hidden />
        ) : (
          <ArrowUp className="h-[18px] w-[18px]" strokeWidth={2.4} aria-hidden />
        )}
      </button>
      <p
        id={modeHintId}
        className={
          mode === 'ask'
            ? 'sr-only'
            : 'col-span-full m-0 px-2 pb-1 text-xs leading-relaxed text-ink-muted'
        }
      >
        {modeHint}
      </p>
    </form>
  );
};
