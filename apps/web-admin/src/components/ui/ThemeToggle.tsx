import { useLingui } from '@lingui/react/macro';
import { Moon, Sun } from 'lucide-react';
import { useTheme } from '@/hooks/useTheme';

const base =
  'flex h-8 w-8 items-center justify-center rounded-full transition-colors focus-visible:outline-2 focus-visible:outline-focus';

/** Segmented light/dark switch (two buttons, current one raised). */
export const ThemeToggle = () => {
  const { theme, setTheme } = useTheme();
  const { t } = useLingui();
  const item = (value: 'light' | 'dark', label: string, Icon: typeof Sun) => (
    <button
      type="button"
      aria-label={label}
      aria-pressed={theme === value}
      title={label}
      onClick={() => setTheme(value)}
      className={`${base} ${theme === value ? 'bg-surface text-ink shadow-sm' : 'text-ink-muted hover:text-ink'}`}
    >
      <Icon className="h-4 w-4" aria-hidden />
    </button>
  );
  return (
    <div
      role="group"
      aria-label={t`Giao diện`}
      className="flex gap-0.5 rounded-full border border-line bg-surface-sunken p-[3px]"
    >
      {item('light', t`Giao diện sáng`, Sun)}
      {item('dark', t`Giao diện tối`, Moon)}
    </div>
  );
};
