import { Trans, useLingui } from '@lingui/react/macro';
import React, { useMemo, useState } from 'react';
import { Check, Clock, ScanEye, Truck } from 'lucide-react';
import { Button } from '@/components/ui/Button';
import { PaperAttachButton, type PaperAttachValue } from '@/components/domain/PaperAttachButton';
import { Dialog } from '@/components/ui/Dialog';
import { closeDialog } from '@/components/ui/dialogActions';
import { Select } from '@/components/ui/Select';
import { useBarnHerd } from '@/hooks/queries/tenant/useBarns';
import { useCreateLotDocument } from '@/hooks/queries/tenant/useLotDocuments';
import {
  useLastChecks,
  useSaleActions,
  useSaleCandidates,
  useSalePlans,
} from '@/hooks/queries/tenant/useSales';
import { useLotKeepers } from '@/hooks/queries/tenant/useTaskPlan';
import { Row, sheetField } from '@/modules/tenant/lots/components/PlanTaskSheet';
import { kgOf, moneyOf } from '@/modules/tenant/lots/lotProfit';
import { decimal } from '../../barns/barnLabels';
import type { Person } from '../dayModel';
import { firstPickupDay, handOutProblem, pickupPast } from '@/modules/tenant/lots/saleHandOut';
import { useFarmSession } from '@/hooks/useFarmSession';
import { useDialogDraft } from '@/hooks/useDialogDraft';

const OPEN = ['PLANNED', 'PARTIALLY_SOLD'];
/** "28/11" of a local business date-time. */
const dm = (at: string | null | undefined) => (at ? `${at.slice(8, 10)}/${at.slice(5, 7)}` : '');
const tempTone = (c: number) =>
  c >= 40 ? 'text-danger' : c >= 39.5 ? 'text-[#b45309] dark:text-[#fbbf24]' : 'text-ink';

/**
 * Xuất bán from Việc hôm nay (Giao việc › Bò): the lot, its cows each with its last full check (nhiệt, cân, tình
 * trạng, quét da, when) and whether it may go at the buyer's time, the deal (buyer, giá/kg, giờ tới lấy) and who
 * weighs and loads them (by default the lot's keeper). Saving makes the ticket and hands out its Cân & giao bò, at
 * the buyer's time. Money is only recorded.
 */
export const SaleTicketSheet: React.FC<{
  date: string;
  people: Person[];
  onClose: () => void;
}> = ({ date, people, onClose }) => {
  const { t } = useLingui();
  const draft = useDialogDraft(`sale-ticket:${date}`);
  const herd = useBarnHerd().data;
  const farmId = useFarmSession().currentFarmId ?? '';
  const plans = useSalePlans(true).data?.items;
  const { create, give } = useSaleActions();
  const addPaper = useCreateLotDocument();
  const [papers, setPapers] = useState<PaperAttachValue>({ draftId: null, files: [] });
  // Lots with cows and no open ticket (one open ticket a lot).
  const taken = useMemo(
    () =>
      new Set((plans ?? []).filter((p) => OPEN.includes(p.status)).map((p) => p.productionBatchId)),
    [plans],
  );
  const lots = useMemo(
    () =>
      (herd?.lots ?? [])
        .filter((l) => l.status === 'ACTIVE' && !taken.has(l.id))
        .map((l) => ({
          ...l,
          cows: (herd?.cattle ?? []).filter((c) => c.productionBatchId === l.id),
        }))
        .filter((l) => l.cows.length > 0),
    [herd, taken],
  );
  const [lotId, setLotId] = draft.useField<string>('lotId', '');
  const lot = lots.find((l) => l.id === lotId) ?? lots[0];
  // The buyer's first morning still ahead: 06:00 today, or tomorrow once it has passed.
  const [day, setDay] = draft.useField('day', () => firstPickupDay(date));
  const [time, setTime] = draft.useField('time', '06:00');
  const [buyer, setBuyer] = draft.useField('buyer', '');
  const [price, setPrice] = draft.useField('price', '');
  const [off, setOff] = useState<Set<string>>(new Set());
  const [who, setWho] = draft.useField('who', '');
  const [error, setError] = useState<string | null>(null);
  const pickup = `${day}T${time}:00`;
  const past = pickupPast(pickup);
  const cows = useMemo(
    () => [...(lot?.cows ?? [])].sort((a, b) => a.code.localeCompare(b.code)),
    [lot],
  );
  const checks = useLastChecks(cows.map((c) => c.id));
  const clear = new Map(
    (useSaleCandidates(lot?.id ?? null, pickup).data ?? []).map((c) => [c.cattleId, c.clearance]),
  );
  const keepers = useLotKeepers(lot?.id).data ?? [];
  const keeper = keepers.find(
    (k) => k.fromDate <= day && (!k.toDate || k.toDate >= day) && k.role === 'PRIMARY',
  )?.membershipId;
  const weigher = who || keeper || '';
  // A cow still in withdrawal at the buyer's time is never sold then: left out, its box locked (no override).
  const inWithdrawal = (id: string) => {
    const cl = clear.get(id);
    return !!cl && !cl.safe;
  };
  const picked = cows.filter((c) => !off.has(c.id) && !inWithdrawal(c.id));
  const p = Number(price) || 0;
  const kg = picked.reduce((s, c) => s + (checks.get(c.id)?.weightKg ?? 0), 0);
  const blocked = cows.filter((c) => inWithdrawal(c.id)).length;
  const uploadingPapers = papers.files.some((f) => f.status === 'uploading');
  const busy = create.isPending || give.isPending || addPaper.isPending;
  const ready =
    !!lot && picked.length > 0 && p > 0 && !!weigher && !busy && !uploadingPapers && !past;
  const n = picked.length;
  const all = cows.length;

  const save = () => {
    if (!lot) return;
    setError(null);
    const lotName = lot.name;
    create.mutate(
      {
        name: t`Xuất bán ${lotName}`,
        expectedSaleDate: day,
        buyer: buyer.trim() || null,
        pricePerKg: p,
        pickupAt: pickup,
        items: picked.map((c) => ({ cattleId: c.id, preparationStatus: 'PLANNED' as const })),
      },
      {
        onSuccess: (plan) => {
          const readyIds = papers.files
            .filter((f) => f.status === 'ready' && f.attachmentId != null)
            .map((f) => f.attachmentId as string);
          const attachPromise =
            readyIds.length > 0 && papers.draftId
              ? addPaper
                  .mutateAsync({
                    lotId: lot.id,
                    body: {
                      draftId: papers.draftId,
                      name: t`Giấy bán bò`,
                      kind: 'INVOICE',
                      attachmentIds: readyIds,
                    },
                  })
                  .catch(() => undefined)
              : Promise.resolve();
          void attachPromise.then(() =>
            give.mutate(
              { planId: plan.id, membershipId: weigher },
              {
                onSuccess: () => {
                  draft.clear();
                  onClose();
                },
                // The ticket stands: its weighing can be handed out again from Lô nuôi › Xuất bán.
                onError: (e) =>
                  void handOutProblem(
                    farmId,
                    e,
                    people.find((x) => x.id === weigher)?.name ?? t`Người này`,
                  ).then((why) => setError(t`Đã lập phiếu, chưa giao được việc cân. ${why}`)),
              },
            ),
          );
        },
        onError: () => setError(t`Chưa lập được phiếu. Thử lại.`),
      },
    );
  };

  return (
    <Dialog
      title={t`Xuất bán`}
      tone="plain"
      width="760px"
      height="min(860px, calc(100dvh - 32px))"
      onClose={onClose}
      header={
        <div className="flex items-center gap-2">
          <span className="inline-flex h-7 items-center gap-1.5 rounded-full bg-white/15 px-2.5 text-[13px] font-semibold text-white shadow-[inset_0_0_0_1px_rgba(255,255,255,.22)]">
            <Truck className="h-3.5 w-3.5" aria-hidden />
            {dm(pickup)} · {time}
          </span>
          <PaperAttachButton
            label={t`Giấy bán bò`}
            value={papers}
            onChange={setPapers}
            disabled={busy}
          />
        </div>
      }
      footer={
        <div className="flex w-full items-center gap-2.5">
          <span className="min-w-0 flex-1 truncate text-[15px] tabular-nums">
            <strong>{n}</strong> <span className="text-ink-muted">{t`con`}</span>
            {kg > 0 && (
              <span className="text-ink-muted">
                {' · '}
                {kgOf(kg)} kg{p > 0 ? ` · ${moneyOf(kg * p)}` : ''}
              </span>
            )}
          </span>
          {error && (
            <span className="max-w-[40%] text-[13px] font-semibold text-danger">{error}</span>
          )}
          <Button type="button" variant="secondary" onClick={closeDialog}>
            <Trans>Huỷ</Trans>
          </Button>
          <Button type="button" variant="brand" disabled={!ready} onClick={save}>
            {busy ? t`Đang giao…` : t`Giao cân & giao ${n} con`}
          </Button>
        </div>
      }
    >
      {lots.length === 0 ? (
        <p className="m-0 p-6 text-center text-[15px] text-ink-muted">
          <Trans>Không có lô nào còn bò mà chưa có phiếu xuất bán.</Trans>
        </p>
      ) : (
        <div className="flex flex-col gap-4 p-5">
          <Row label={t`Lô`}>
            <Select
              value={lot?.id ?? ''}
              onChange={(v) => {
                setLotId(v);
                setOff(new Set());
                setWho('');
              }}
              aria-label={t`Lô`}
              className="min-w-0 flex-1"
              options={lots.map((l) => ({ value: l.id, label: `${l.name} · ${l.cows.length}` }))}
            />
          </Row>
          <Row label={t`Giờ tới lấy`}>
            <input
              type="date"
              min={date}
              value={day}
              aria-label={t`Ngày tới lấy`}
              onChange={(e) => e.target.value && setDay(e.target.value)}
              className={`${sheetField} px-3 tabular-nums`}
            />
            <input
              type="time"
              value={time}
              aria-label={t`Giờ tới lấy`}
              onChange={(e) => e.target.value && setTime(e.target.value)}
              className={`${sheetField} w-[110px] px-3 tabular-nums`}
            />
            {past && (
              <span className="shrink-0 text-[13px] font-semibold text-danger">{t`Giờ này đã qua`}</span>
            )}
          </Row>
          <Row label={t`Khách`}>
            <input
              value={buyer}
              placeholder={t`Nhập tên khách`}
              aria-label={t`Khách`}
              maxLength={200}
              onChange={(e) => setBuyer(e.target.value)}
              className={`${sheetField} min-w-0 flex-1 px-3`}
            />
          </Row>
          <Row label={t`Giá/kg`}>
            <input
              inputMode="numeric"
              value={price}
              aria-label={t`Giá/kg`}
              placeholder="0"
              onChange={(e) => setPrice(e.target.value.replace(/\D/g, ''))}
              className={`${sheetField} w-[160px] px-3 text-right tabular-nums`}
            />
          </Row>
          <Row label={t`Người cân`}>
            <Select
              value={weigher}
              onChange={setWho}
              aria-label={t`Người cân`}
              className="min-w-0 flex-1"
              placeholder={t`Chọn người`}
              options={people.map((x) => ({
                value: x.id,
                label: x.id === keeper ? `${x.name} · ${t`trông lô`}` : x.name,
              }))}
            />
          </Row>

          <section className="flex flex-col">
            <div className="grid grid-cols-[28px_minmax(90px,1fr)_52px_58px_64px_22px_22px_minmax(70px,auto)] items-center gap-2 border-b border-line px-1 pb-2 text-[12.5px] font-semibold text-ink-muted">
              <span />
              <span>{t`Bò · ${n}/${all}`}</span>
              <span title={t`Lần đo gần nhất`}>
                <Clock className="h-3.5 w-3.5" aria-hidden />
              </span>
              <span className="text-right">°C</span>
              <span className="text-right">kg</span>
              <span title={t`Tình trạng`} />
              <span title={t`Quét da`} />
              <span className="text-right">{blocked ? t`${blocked} chặn` : ''}</span>
            </div>
            {cows.map((c) => {
              const check = checks.get(c.id);
              const cl = clear.get(c.id);
              const stop = cl && !cl.safe;
              const until = dm(cl?.clearAt);
              const lsd = check?.shots.some((s) => s.label === 'LSD') ?? false;
              const on = !off.has(c.id) && !stop;
              const code = c.code;
              return (
                <label
                  key={c.id}
                  title={stop ? t`Còn phân rã thuốc: bán được từ ${until}` : undefined}
                  className={`grid ${stop ? 'cursor-not-allowed' : 'cursor-pointer'} grid-cols-[28px_minmax(90px,1fr)_52px_58px_64px_22px_22px_minmax(70px,auto)] items-center gap-2 border-b border-line px-1 py-2 hover:bg-surface-sunken ${on ? '' : 'opacity-50'}`}
                >
                  <span className="inline-flex h-5 w-5 items-center justify-center rounded-[6px] shadow-[inset_0_0_0_1.5px_var(--color-line-strong)]">
                    <input
                      type="checkbox"
                      checked={on}
                      disabled={!!stop}
                      aria-label={t`Bán ${code}`}
                      onChange={() =>
                        setOff((now) => {
                          const next = new Set(now);
                          if (next.has(c.id)) next.delete(c.id);
                          else next.add(c.id);
                          return next;
                        })
                      }
                      className="peer sr-only"
                    />
                    {on && <Check className="h-3.5 w-3.5 text-brand-ink" aria-hidden />}
                  </span>
                  <span className="truncate text-[15px] font-bold text-ink tabular-nums">
                    {c.code}
                  </span>
                  <span className="text-[12.5px] text-ink-muted tabular-nums">{dm(check?.at)}</span>
                  <span
                    className={`text-right text-[14px] font-semibold tabular-nums ${check?.temperature != null ? tempTone(check.temperature) : 'text-ink-placeholder'}`}
                  >
                    {check?.temperature != null ? `${decimal(check.temperature, 1)}°` : '—'}
                  </span>
                  <span className="text-right text-[14px] font-semibold text-ink tabular-nums">
                    {check?.weightKg != null ? kgOf(check.weightKg, 1) : '—'}
                  </span>
                  <span
                    title={
                      check?.healthy === false
                        ? t`Không khoẻ`
                        : check?.healthy
                          ? t`Khoẻ`
                          : t`Tình trạng`
                    }
                    className={`h-2.5 w-2.5 justify-self-center rounded-full ${check?.healthy == null ? 'bg-line' : check.healthy ? 'bg-brand' : 'bg-danger'}`}
                  />
                  <span title={lsd ? t`AI nghi nốt` : t`Quét da`} className="justify-self-center">
                    <ScanEye
                      className={`h-4 w-4 ${!check ? 'text-ink-placeholder' : lsd ? 'text-danger' : 'text-brand-ink'}`}
                      aria-hidden
                    />
                  </span>
                  <span
                    title={stop ? t`Còn phân rã thuốc` : undefined}
                    className="text-right text-[12.5px] font-semibold text-danger tabular-nums"
                  >
                    {stop ? (until ? t`đến ${until}` : t`chưa rõ`) : ''}
                  </span>
                </label>
              );
            })}
          </section>
        </div>
      )}
    </Dialog>
  );
};
