import { useLingui, Trans } from '@lingui/react/macro';
import React from 'react';
import { BookOpen, Check, ChevronDown } from 'lucide-react';
import type { CareTemplate } from '@/api/tenant/careTemplates';
import { glassControlClass, menuItemClass, menuPanelClass } from '@/components/ui/classes';
import { useDetailsDismiss } from '@/components/ui/useDetailsDismiss';

/**
 * The saved ways of raising as one glass drop-down: pick one to open its calendar. New, duplicate and delete
 * are the toolbar's icons.
 */
export const MethodPicker: React.FC<{
  methods: CareTemplate[];
  currentId: string | undefined;
  label: string;
  onOpen: (id: string) => void;
}> = ({ methods, currentId, label, onOpen }) => {
  const { t } = useLingui();
  const { ref, close, onToggle } = useDetailsDismiss();
  return (
    <details ref={ref} onToggle={onToggle} className="relative shrink-0">
      <summary
        className={`${glassControlClass} max-w-[260px] cursor-pointer list-none font-bold text-ink hover:bg-white/80 focus-visible:outline-2 focus-visible:outline-focus dark:hover:bg-white/10 [&::-webkit-details-marker]:hidden`}
      >
        <BookOpen className="h-4 w-4 shrink-0 text-brand-ink" aria-hidden />
        <span className="truncate">{label}</span>
        <ChevronDown className="h-4 w-4 shrink-0 text-ink-muted" aria-hidden />
      </summary>
      <div
        role="menu"
        aria-label={t`Phương pháp chăm sóc`}
        className={`${menuPanelClass} left-0 w-[300px]`}
      >
        <span className="px-3 pb-1 pt-1.5 text-[11.5px] font-bold uppercase tracking-[.07em] text-ink-muted">
          <Trans>Phương pháp đã lưu ·</Trans> {methods.length}
        </span>
        {methods.length === 0 && (
          <span className="px-3 py-2 text-[13px] text-ink-placeholder">
            <Trans>Chưa có phương pháp nào.</Trans>
          </span>
        )}
        {methods.map((m) => (
          <button
            key={m.id}
            type="button"
            role="menuitem"
            onClick={() => {
              close();
              onOpen(m.id);
            }}
            className={`${menuItemClass} h-auto py-2 ${m.id === currentId ? 'bg-[color-mix(in_srgb,var(--color-brand)_8%,transparent)] text-brand-ink' : 'bg-transparent text-ink'}`}
          >
            <span className="flex min-w-0 flex-1 flex-col">
              <span className="truncate">{m.name}</span>
              <span className="text-xs font-medium text-ink-muted">
                {m.lengthDays} <Trans>ngày ·</Trans> {m.phases.length} <Trans>giai đoạn ·</Trans>{' '}
                {m.lotCount} <Trans>lô đang dùng</Trans>
              </span>
            </span>
            {m.id === currentId && <Check className="h-4 w-4 shrink-0" aria-hidden />}
          </button>
        ))}
      </div>
    </details>
  );
};
