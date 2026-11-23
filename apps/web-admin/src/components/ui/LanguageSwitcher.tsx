import React, { useEffect, useId, useRef, useState } from 'react';
import { Check, ChevronDown, Globe } from 'lucide-react';
import { useLingui } from '@lingui/react/macro';
import { LOCALE_NAMES, LOCALES, type SupportedLocale } from '@smartcattle/i18n';
import { useLanguage } from '../../hooks/useLanguage';

// The pseudo language (stretched, accented text) is a developer tool for spotting untranslated strings.
const CHOICES: SupportedLocale[] = import.meta.env.DEV ? [...LOCALES, 'pseudo'] : [...LOCALES];

type Variant = 'app' | 'auth' | 'landing';

interface LanguageSwitcherProps {
  /** app: header icon row (design tokens); auth: sign-in panel; landing: marketing navbar glass. */
  variant?: Variant;
  /** Dark marketing/auth surfaces; the app variant follows the theme tokens instead. */
  isDark?: boolean;
}

const TRIGGER: Record<Variant, (dark: boolean) => string> = {
  app: () =>
    'h-9 px-3 rounded-full border border-line bg-surface text-ink hover:bg-surface-sunken focus-visible:outline-2 focus-visible:outline-focus',
  auth: (dark) =>
    `h-8 px-2.5 rounded-full border ${dark ? 'bg-zinc-800 border-zinc-700 text-zinc-200 hover:bg-zinc-700' : 'bg-zinc-100 border-zinc-200 text-zinc-700 hover:bg-zinc-200'}`,
  landing: (dark) =>
    `h-9 px-3 rounded-full border ${dark ? 'bg-white/10 border-white/20 text-white hover:bg-white/20' : 'bg-white border-neutral-300 text-neutral-800 hover:bg-neutral-100 shadow-sm'}`,
};

/** Globe + language code; opens a short list of languages, each written in itself. */
export const LanguageSwitcher: React.FC<LanguageSwitcherProps> = ({
  variant = 'auth',
  isDark = false,
}) => {
  const { language, setLanguage } = useLanguage();
  const { t } = useLingui();
  const [open, setOpen] = useState(false);
  const root = useRef<HTMLDivElement>(null);
  const menuId = useId();
  const dark = variant === 'app' ? false : isDark;
  const languageName = LOCALE_NAMES[language];

  useEffect(() => {
    if (!open) return;
    const onDown = (event: MouseEvent) => {
      if (!root.current?.contains(event.target as Node)) setOpen(false);
    };
    document.addEventListener('mousedown', onDown);
    return () => document.removeEventListener('mousedown', onDown);
  }, [open]);

  const menuSurface =
    variant === 'app'
      ? 'bg-surface border-line text-ink'
      : dark
        ? 'bg-[#0f1714] border-zinc-800 text-zinc-200 shadow-black/70'
        : 'bg-white border-zinc-200 text-zinc-800 shadow-emerald-950/15';
  const rowHover =
    variant === 'app' ? 'hover:bg-surface-sunken' : dark ? 'hover:bg-white/10' : 'hover:bg-zinc-50';

  return (
    <div
      ref={root}
      className="relative inline-block"
      onKeyDown={(event) => {
        if (event.key === 'Escape' && open) {
          setOpen(false);
          root.current?.querySelector('button')?.focus();
        }
      }}
    >
      <button
        type="button"
        onClick={() => setOpen((prev) => !prev)}
        aria-haspopup="menu"
        aria-expanded={open}
        aria-controls={menuId}
        aria-label={t`Ngôn ngữ: ${languageName}`}
        title={t`Đổi ngôn ngữ`}
        className={`inline-flex items-center gap-1.5 text-xs font-bold transition-colors cursor-pointer ${TRIGGER[variant](dark)}`}
      >
        <Globe
          className={`w-4 h-4 shrink-0 ${variant === 'app' ? 'text-brand' : dark ? 'text-mkt-lime' : 'text-mkt-green'}`}
          aria-hidden
        />
        <span className="font-mono text-[11px] tracking-wider uppercase">
          {language === 'pseudo' ? 'ps' : language}
        </span>
        <ChevronDown
          className={`w-3 h-3 opacity-60 transition-transform ${open ? 'rotate-180' : ''}`}
          aria-hidden
        />
      </button>

      {open && (
        <div
          id={menuId}
          role="menu"
          aria-label={t`Chọn ngôn ngữ`}
          className={`absolute right-0 mt-2 min-w-40 rounded-2xl border shadow-xl py-1.5 z-50 ${menuSurface}`}
        >
          {CHOICES.map((code) => {
            const on = code === language;
            return (
              <button
                key={code}
                type="button"
                role="menuitemradio"
                aria-checked={on}
                lang={code === 'pseudo' ? undefined : code}
                onClick={() => {
                  setLanguage(code);
                  setOpen(false);
                }}
                className={`w-full flex items-center gap-2.5 px-3 py-2 text-[13px] text-left cursor-pointer transition-colors ${rowHover} ${on ? 'font-bold' : 'font-medium'}`}
              >
                <span
                  aria-hidden
                  className={`inline-flex h-5 min-w-7 items-center justify-center rounded-md px-1 font-mono text-[10px] font-bold uppercase ${
                    variant === 'app'
                      ? 'bg-surface-sunken text-ink-muted'
                      : dark
                        ? 'bg-white/10'
                        : 'bg-zinc-100 text-zinc-600'
                  }`}
                >
                  {code === 'pseudo' ? 'ps' : code}
                </span>
                <span className="flex-1">{LOCALE_NAMES[code]}</span>
                <Check
                  className={`w-3.5 h-3.5 ${on ? 'opacity-100' : 'opacity-0'} ${variant === 'app' ? 'text-brand' : dark ? 'text-mkt-lime' : 'text-mkt-green'}`}
                  aria-hidden
                />
              </button>
            );
          })}
        </div>
      )}
    </div>
  );
};
