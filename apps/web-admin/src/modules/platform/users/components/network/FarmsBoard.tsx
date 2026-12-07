import { useLingui } from '@lingui/react/macro';
import {
  ChevronLeft,
  ChevronRight,
  LayoutGrid,
  Map as MapIcon,
  Pause,
  Play,
  Search,
} from 'lucide-react';
import React, { useCallback, useDeferredValue, useEffect, useMemo, useState } from 'react';
import { useNavigate, useSearchParams } from 'react-router-dom';
import { QueryState } from '@/components/ui/QueryState';
import { Tooltip } from '@/components/ui/Tooltip';
import { panelClass } from '@/components/ui/classes';
import { useAccounts } from '@/hooks/queries/admin/useAccounts';
import {
  useFarmCards,
  useNetworkFarm,
  useNetworkPerson,
  useNetworkSummary,
  useProvinceFarms,
} from '@/hooks/queries/admin/useActivity';
import { FarmMap } from './FarmMap';
import { FarmPanel, OverviewPanel, PersonPanel, ProvincePanel } from './NetworkPanel';
import { RosterCards } from './RosterCards';
import { asOfMonth, REGIONS, useVnMap, WHOLE, type MapPerson, type MapView } from './networkModel';

const PAGE = 24;

/**
 * Trang trại: who works where. A map of Vietnam (or the farms as cards) beside a panel for whatever is chosen — a
 * farm, a person, a crowded province, or the network's totals. The map reads the network in layers: the summary's
 * counts per province far out, then only the farms of the provinces in view close up. The replay bar asks every layer
 * "as of" the end of a past month, from the membership history. The chosen farm is the path (/users/farms/:farmId);
 * the person (?p=), province (?prov=), view (?v=cards) and card page (?page=) live in the query string.
 */
export const FarmsBoard: React.FC<{ farmId?: string }> = ({ farmId }) => {
  const { t } = useLingui();
  const navigate = useNavigate();
  const [params] = useSearchParams();
  const cards = params.get('v') === 'cards';
  const personId = params.get('p') ?? undefined;
  const province = params.get('prov') ?? undefined;
  const cardPage = Math.max(0, Number(params.get('page') ?? 0) || 0);
  const [view, setView] = useState<MapView>(WHOLE);
  const [month, setMonth] = useState<string | null>(null);
  const [playing, setPlaying] = useState(false);
  const [query, setQuery] = useState('');
  const [visible, setVisible] = useState<string[]>([]);
  const asOf = asOfMonth(month);

  const vnMap = useVnMap();
  const now = useNetworkSummary();
  const summary = useNetworkSummary(asOf);
  const shown = useProvinceFarms(cards ? [] : visible, asOf);
  const crowded = useProvinceFarms(province ? [province] : [], asOf);
  const farm = useNetworkFarm(farmId, asOf);
  const person = useNetworkPerson(personId, asOf);
  const typed = useDeferredValue(query.trim());
  const cardList = useFarmCards(cards ? typed : '', cards ? cardPage : 0);
  const peopleHits = useAccounts(!cards && typed.length >= 2 ? typed : '', undefined);
  const farmHits = useFarmCards(!cards && typed.length >= 2 ? typed : '', 0);

  const months = useMemo(() => (now.data?.months ?? []).map((m) => m.month), [now.data]);
  const joins = useMemo(() => (now.data?.months ?? []).map((m) => m.joined), [now.data]);
  const counts = useMemo(
    () => new Map((summary.data?.provinces ?? []).map((p) => [p.code, p.farms])),
    [summary.data],
  );
  const centroids = useMemo(
    () => new Map((vnMap.data?.provinces ?? []).map((p) => [p.code, p])),
    [vnMap.data],
  );
  const mapPerson: MapPerson | undefined = person.data
    ? {
        id: person.data.userId,
        places: person.data.places.map((p) => ({ farmId: p.farmId, provinceCode: p.provinceCode })),
      }
    : undefined;

  // Replay: one month every 0.8 s from the first, then stop on the present.
  useEffect(() => {
    if (!playing) return;
    const timer = window.setInterval(() => {
      setMonth((m) => {
        const i = m ? months.indexOf(m) : months.length - 1;
        if (i >= months.length - 1) {
          setPlaying(false);
          return null;
        }
        return months[i + 1];
      });
    }, 800);
    return () => window.clearInterval(timer);
  }, [playing, months]);

  const go = useCallback(
    (path: string, change: Record<string, string | null>) => {
      const next = new URLSearchParams(params);
      for (const [k, v] of Object.entries(change)) {
        if (v) next.set(k, v);
        else next.delete(k);
      }
      const q = next.toString();
      navigate({ pathname: path, search: q ? `?${q}` : '' });
    },
    [navigate, params],
  );
  const focusProvince = (code: string | null | undefined) => {
    const c = code ? centroids.get(code) : undefined;
    if (c) setView({ cx: c.x, cy: c.y, k: Math.max(view.k, 5) });
  };
  const pickFarm = (id: string) => go(`/users/farms/${id}`, { prov: null });
  const pickPerson = (id: string) => go('/users/farms', { p: id, prov: null });
  const pickProvince = (code: string) => go('/users/farms', { prov: code });

  const hits = useMemo(() => {
    if (cards || typed.length < 2) return [];
    const ps = (peopleHits.data?.items ?? [])
      .filter((a) => !a.platformRole)
      .slice(0, 5)
      .map((a) => ({
        key: `p${a.id}`,
        label: a.displayName || a.username,
        kind: a.ownedFarms ? t`Chủ trại` : a.workerFarms ? t`Nhân viên` : t`Chưa có trại`,
        pick: () => pickPerson(a.id),
      }));
    const fs = (farmHits.data?.items ?? []).slice(0, 4).map((f) => ({
      key: `f${f.id}`,
      label: f.name,
      kind: f.provinceName ?? t`Trang trại`,
      pick: () => {
        pickFarm(f.id);
        focusProvince(f.provinceCode);
      },
    }));
    return [...ps, ...fs];
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [cards, typed, peopleHits.data, farmHits.data]);

  const at = month ?? months[months.length - 1];
  const atIndex = months.indexOf(at);
  const monthLabel = at ? `T${Number(at.slice(5, 7))}/${at.slice(0, 4)}` : '';
  const maxJoin = Math.max(1, ...joins);

  const panel = farmId ? (
    farm.data ? (
      <FarmPanel
        key={farm.data.id}
        farm={farm.data}
        person={personId}
        onPerson={pickPerson}
        onClose={() => go('/users/farms', {})}
      />
    ) : (
      <QueryState isLoading={farm.isLoading} error={farm.error} onRetry={() => void farm.refetch()}>
        <p className="m-0 p-5 text-[13px] text-ink-muted">{t`Trại chưa có vào lúc này`}</p>
      </QueryState>
    )
  ) : province && centroids.get(province) ? (
    <ProvincePanel
      name={centroids.get(province)!.name}
      total={counts.get(province) ?? crowded.farms.length}
      farms={crowded.farms}
      truncated={crowded.truncated}
      loading={crowded.isLoading}
      onFarm={pickFarm}
      onClose={() => go('/users/farms', { prov: null })}
    />
  ) : person.data ? (
    <PersonPanel
      person={person.data}
      onFarm={pickFarm}
      onClose={() => go('/users/farms', { p: null })}
    />
  ) : summary.data ? (
    <OverviewPanel summary={summary.data} onPerson={pickPerson} onFarm={pickFarm} />
  ) : null;

  const replayLabel = playing ? t`Dừng` : t`Phát lại từ tháng đầu`;
  const replay = (
    <div className="absolute bottom-4 left-4 flex w-[min(520px,calc(100%-2rem))] items-center gap-3 rounded-2xl bg-surface/95 px-3 py-2.5 shadow-[0_0_0_1px_var(--color-line),0_16px_34px_-22px_rgba(15,23,42,.45)]">
      <Tooltip label={replayLabel} side="top">
        <button
          type="button"
          aria-label={replayLabel}
          onClick={() => {
            if (playing) return setPlaying(false);
            setMonth(months[0] ?? null);
            setPlaying(true);
          }}
          className="flex h-10 w-10 shrink-0 cursor-pointer items-center justify-center rounded-full border-0 bg-brand text-on-brand hover:bg-brand-hover"
        >
          {playing ? (
            <Pause className="h-4 w-4" aria-hidden />
          ) : (
            <Play className="h-4 w-4" aria-hidden />
          )}
        </button>
      </Tooltip>
      <div className="flex min-w-0 flex-1 flex-col">
        <div className="flex h-7 items-end gap-[3px]">
          {months.map((m, i) => {
            const when = `T${Number(m.slice(5, 7))}/${m.slice(0, 4)}`;
            const joined = joins[i];
            return (
              <button
                key={m}
                type="button"
                aria-label={t`${when}: ${joined} người vào trại`}
                onClick={() => {
                  setPlaying(false);
                  setMonth(i === months.length - 1 ? null : m);
                }}
                className="flex h-7 min-w-0 flex-1 cursor-pointer items-end justify-center border-0 bg-transparent p-0"
              >
                <span
                  className={`w-full max-w-[18px] rounded-t-[3px] ${i <= atIndex ? 'bg-brand' : 'bg-line-strong'}`}
                  style={{ height: 3 + (joined / maxJoin) * 24 }}
                />
              </button>
            );
          })}
        </div>
        <input
          type="range"
          min={0}
          max={Math.max(0, months.length - 1)}
          value={Math.max(0, atIndex)}
          aria-label={t`Xem mạng lưới tới tháng`}
          onChange={(e) => {
            setPlaying(false);
            const i = Number(e.target.value);
            setMonth(i === months.length - 1 ? null : months[i]);
          }}
          className="mt-1 w-full accent-[var(--color-brand)]"
        />
      </div>
      <span className="w-[72px] shrink-0 text-right text-[14px] font-extrabold tabular-nums text-ink">
        {monthLabel}
      </span>
    </div>
  );

  const regionLabels: Record<string, string> = {
    all: t`Cả nước`,
    north: t`Miền Bắc`,
    centre: t`Miền Trung`,
    south: t`Miền Nam`,
  };
  const regions = (
    <div className="absolute left-4 top-4 flex rounded-xl bg-surface/95 p-1 shadow-[0_0_0_1px_var(--color-line),0_10px_26px_-18px_rgba(15,23,42,.4)]">
      {REGIONS.map((r) => {
        const on = r.view.cx === view.cx && r.view.cy === view.cy && r.view.k === view.k;
        return (
          <button
            key={r.key}
            type="button"
            aria-pressed={on}
            onClick={() => setView(r.view)}
            className={`h-8 cursor-pointer rounded-[9px] border-0 px-3 text-[13px] font-bold ${on ? 'bg-brand text-on-brand' : 'bg-transparent text-ink-muted hover:text-ink'}`}
          >
            {regionLabels[r.key]}
          </button>
        );
      })}
    </div>
  );

  const cardTotal = cardList.data?.page.totalElements ?? 0;
  const cardPages = cardList.data?.page.totalPages ?? 0;
  const first = cardPage * PAGE + 1;
  const last = Math.min(cardTotal, (cardPage + 1) * PAGE);
  const pagerClass =
    'flex h-8 w-8 cursor-pointer items-center justify-center rounded-lg border border-line bg-surface text-ink disabled:cursor-default disabled:opacity-40';

  return (
    <div className="flex min-h-0 flex-1 flex-col gap-3">
      <div
        role="toolbar"
        aria-label={t`Công cụ trang trại`}
        className="flex shrink-0 items-center gap-2"
      >
        <div className="relative w-[min(420px,100%)]">
          <label className="flex h-10 items-center gap-2 rounded-full bg-surface px-4 text-ink-muted shadow-[0_0_0_1px_var(--color-line)] focus-within:shadow-[0_0_0_2px_color-mix(in_srgb,var(--color-brand)_45%,transparent)]">
            <Search className="h-4 w-4 shrink-0" aria-hidden />
            <span className="sr-only">{t`Tìm người hoặc trại`}</span>
            <input
              type="search"
              value={query}
              onChange={(e) => {
                setQuery(e.target.value);
                if (cards && cardPage)
                  go(farmId ? `/users/farms/${farmId}` : '/users/farms', { page: null });
              }}
              onKeyDown={(e) => {
                if (e.key === 'Escape') setQuery('');
                if (e.key === 'Enter' && hits[0]) {
                  hits[0].pick();
                  setQuery('');
                }
              }}
              placeholder={t`Tìm người, trại`}
              className="min-w-0 flex-1 border-0 bg-transparent text-sm text-ink outline-none placeholder:text-ink-placeholder"
            />
          </label>
          {hits.length > 0 && (
            <ul className="absolute left-0 right-0 top-12 z-30 m-0 list-none overflow-hidden rounded-2xl bg-surface p-0 shadow-[0_0_0_1px_var(--color-line),0_22px_48px_-16px_rgba(15,23,42,.35)]">
              {hits.map((h) => (
                <li key={h.key} className="border-b border-line last:border-b-0">
                  <button
                    type="button"
                    onClick={() => {
                      h.pick();
                      setQuery('');
                    }}
                    className="flex h-11 w-full cursor-pointer items-center justify-between gap-3 border-0 bg-transparent px-4 text-left hover:bg-surface-sunken"
                  >
                    <span className="truncate text-[13.5px] font-semibold text-ink">{h.label}</span>
                    <span className="shrink-0 text-[12.5px] text-ink-muted">{h.kind}</span>
                  </button>
                </li>
              ))}
            </ul>
          )}
        </div>
        {asOf && (
          <span className="text-[13px] font-semibold text-brand-ink">{t`Đang xem ${monthLabel}`}</span>
        )}
        <div className="ml-auto flex rounded-full bg-surface p-1 shadow-[0_0_0_1px_var(--color-line)]">
          {[
            { on: !cards, label: t`Bản đồ`, icon: MapIcon, v: null },
            { on: cards, label: t`Thẻ`, icon: LayoutGrid, v: 'cards' },
          ].map((o) => (
            <Tooltip key={o.label} label={o.label} align="end">
              <button
                type="button"
                aria-label={o.label}
                aria-pressed={o.on}
                onClick={() =>
                  go(farmId ? `/users/farms/${farmId}` : '/users/farms', { v: o.v, page: null })
                }
                className={`flex h-8 w-10 cursor-pointer items-center justify-center rounded-full border-0 ${o.on ? 'bg-brand text-on-brand' : 'bg-transparent text-ink-muted hover:text-ink'}`}
              >
                <o.icon className="h-4 w-4" aria-hidden />
              </button>
            </Tooltip>
          ))}
        </div>
      </div>

      <QueryState
        isLoading={now.isLoading || (!cards && vnMap.isLoading)}
        error={now.error ?? (!cards ? vnMap.error : null)}
        onRetry={() => {
          void now.refetch();
          void vnMap.refetch();
        }}
      >
        <div className="grid min-h-0 flex-1 gap-4 lg:grid-cols-[minmax(0,1fr)_400px]">
          {cards ? (
            <div className="flex min-h-0 flex-col gap-3">
              <RosterCards
                farms={cardList.data?.items ?? []}
                person={personId}
                selectedFarm={farmId}
                onPerson={pickPerson}
                onFarm={pickFarm}
                onMap={(id) => {
                  const f = cardList.data?.items.find((x) => x.id === id);
                  go(`/users/farms/${id}`, { v: null, prov: null, page: null });
                  focusProvince(f?.provinceCode);
                }}
              />
              <footer className="flex h-11 shrink-0 items-center justify-between px-1 text-[13px] text-ink-muted">
                <span className="tabular-nums">
                  {cardTotal ? t`${first}–${last} trong ${cardTotal} trại` : t`Không có trại khớp`}
                </span>
                <span className="flex gap-1.5">
                  <button
                    type="button"
                    aria-label={t`Trang trước`}
                    disabled={cardPage === 0}
                    onClick={() =>
                      go('/users/farms', { page: cardPage - 1 ? String(cardPage - 1) : null })
                    }
                    className={pagerClass}
                  >
                    <ChevronLeft className="h-4 w-4" aria-hidden />
                  </button>
                  <button
                    type="button"
                    aria-label={t`Trang sau`}
                    disabled={cardPage + 1 >= cardPages}
                    onClick={() => go('/users/farms', { page: String(cardPage + 1) })}
                    className={pagerClass}
                  >
                    <ChevronRight className="h-4 w-4" aria-hidden />
                  </button>
                </span>
              </footer>
            </div>
          ) : (
            vnMap.data && (
              <section
                aria-label={t`Bản đồ trang trại`}
                className={`${panelClass} relative min-h-[420px]`}
              >
                <FarmMap
                  map={vnMap.data}
                  counts={counts}
                  farms={shown.farms}
                  onVisible={setVisible}
                  view={view}
                  onView={setView}
                  selectedFarm={farmId}
                  person={mapPerson}
                  province={province}
                  onFarm={pickFarm}
                  onPerson={pickPerson}
                  onProvince={pickProvince}
                  overlay={
                    <>
                      {regions}
                      {months.length > 1 && replay}
                    </>
                  }
                />
              </section>
            )
          )}
          <aside
            aria-label={t`Chi tiết`}
            className={`${panelClass} flex min-h-0 flex-col bg-surface`}
          >
            {panel}
          </aside>
        </div>
      </QueryState>
    </div>
  );
};
