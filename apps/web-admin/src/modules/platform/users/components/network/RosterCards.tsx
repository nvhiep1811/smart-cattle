import { useLingui } from '@lingui/react/macro';
import { MapPin } from 'lucide-react';
import React from 'react';
import type { NetworkFarm } from '@/api/admin/activity';
import { Avatar } from '@/components/ui/Avatar';
import { Tooltip } from '@/components/ui/Tooltip';
import { brandHeaderClass, glassIconButtonClass, panelClass } from '@/components/ui/classes';
import { roleLabel, seenThisWeek } from '../../labels';

/**
 * A page of farms as cards: the owner on top, the people under, each with how many farms they work on. Choosing a person
 * rings every card they are on and dims the rest; the pin button shows the farm on the map.
 */
export const RosterCards: React.FC<{
  farms: NetworkFarm[];
  person?: string;
  selectedFarm?: string;
  onPerson: (id: string) => void;
  onFarm: (id: string) => void;
  onMap: (id: string) => void;
}> = ({ farms, person, selectedFarm, onPerson, onFarm, onMap }) => {
  const { t } = useLingui();
  return (
    <div className="grid min-h-0 flex-1 auto-rows-[420px] grid-cols-[repeat(auto-fill,minmax(260px,1fr))] -m-1 gap-4 overflow-y-auto p-1 [scrollbar-width:none] [&::-webkit-scrollbar]:hidden">
      {farms.map((farm) => {
        const here = !!person && farm.members.some((m) => m.userId === person);
        const dim = !!person && !here;
        const headcount = farm.members.length;
        return (
          <section
            key={farm.id}
            aria-label={farm.name}
            className={`${panelClass} flex min-h-0 flex-col bg-surface transition-opacity ${dim ? 'opacity-45' : ''} ${here ? 'shadow-[0_0_0_3px_#c2410c]!' : farm.id === selectedFarm ? 'shadow-[0_0_0_3px_var(--color-ink)]!' : ''}`}
          >
            <header
              className={`${brandHeaderClass} flex h-[68px] shrink-0 items-center gap-2 pl-4 pr-3`}
            >
              <button
                type="button"
                onClick={() => onFarm(farm.id)}
                className="flex min-w-0 flex-1 cursor-pointer flex-col items-start border-0 bg-transparent p-0 text-left text-white"
              >
                <span className="max-w-full truncate text-[15px] font-bold">{farm.name}</span>
                <span className="max-w-full truncate text-[12.5px] text-white/90">
                  {[farm.provinceName, t`${headcount} người`].filter(Boolean).join(' · ')}
                </span>
              </button>
              {farm.provinceCode && (
                <Tooltip label={t`Xem trên bản đồ`} align="end">
                  <button
                    type="button"
                    aria-label={t`Xem trên bản đồ`}
                    onClick={() => onMap(farm.id)}
                    className={glassIconButtonClass}
                  >
                    <MapPin className="h-4 w-4" aria-hidden />
                  </button>
                </Tooltip>
              )}
            </header>
            <ul className="m-0 min-h-0 flex-1 list-none overflow-y-auto p-0 [scrollbar-width:none] [&::-webkit-scrollbar]:hidden">
              {farm.members.map((m) => {
                const on = m.userId === person;
                const many = m.farms;
                return (
                  <li key={m.userId} className="border-b border-line last:border-b-0">
                    <button
                      type="button"
                      onClick={() => onPerson(m.userId)}
                      aria-pressed={on}
                      className={`flex h-[50px] w-full cursor-pointer items-center gap-2.5 border-0 px-3.5 text-left focus-visible:outline-2 focus-visible:-outline-offset-2 focus-visible:outline-focus ${on ? 'bg-[color-mix(in_srgb,#c2410c_12%,var(--color-surface))]' : m.role === 'FARM_OWNER' ? 'bg-[color-mix(in_srgb,var(--color-brand)_5%,var(--color-surface))] hover:bg-surface-sunken' : 'bg-transparent hover:bg-surface-sunken'}`}
                    >
                      <Avatar name={m.name} size={30} />
                      <span className="flex min-w-0 flex-1 flex-col">
                        <span
                          className={`truncate text-[13.5px] ${m.role === 'FARM_OWNER' ? 'font-bold' : 'font-semibold'} text-ink`}
                        >
                          {m.name}
                        </span>
                        <span className="truncate text-[11.5px] text-ink-muted">
                          {roleLabel(m.role)}
                        </span>
                      </span>
                      {many > 1 && (
                        <span className="shrink-0 text-[12px] font-bold tabular-nums text-[#c2410c] dark:text-[#fb923c]">
                          {t`${many} trại`}
                        </span>
                      )}
                      <span
                        role="img"
                        aria-label={
                          !m.enabled
                            ? t`Đã khoá`
                            : seenThisWeek(m.lastSeenAt)
                              ? t`Có hoạt động trong 7 ngày`
                              : t`Hơn 7 ngày chưa vào`
                        }
                        className={`h-2 w-2 shrink-0 rounded-full ${!m.enabled ? 'bg-danger' : seenThisWeek(m.lastSeenAt) ? 'bg-success' : 'bg-line-strong'}`}
                      />
                    </button>
                  </li>
                );
              })}
              {!farm.members.length && (
                <li className="px-4 py-3 text-[13px] text-ink-muted">{t`Chưa có ai`}</li>
              )}
            </ul>
          </section>
        );
      })}
    </div>
  );
};
