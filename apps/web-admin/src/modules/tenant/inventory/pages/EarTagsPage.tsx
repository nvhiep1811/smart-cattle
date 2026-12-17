import { useLingui, Trans } from '@lingui/react/macro';
import { t } from '@lingui/core/macro';
import React, { useMemo, useState } from 'react';
import {
  Ban,
  CircleCheck,
  CircleDashed,
  Hourglass,
  Layers,
  LogOut,
  Plus,
  Settings,
  Tag,
  TriangleAlert,
} from 'lucide-react';
import { Link } from 'react-router-dom';
import type { EarTag, EarTagStatus } from '@/api/tenant/earTags';
import { ActionMenu } from '@/components/ui/ActionMenu';
import { Button } from '@/components/ui/Button';
import { glassBackdropClass, panelClass } from '@/components/ui/classes';
import { ConfirmDialog } from '@/components/ui/ConfirmDialog';
import { Dialog } from '@/components/ui/Dialog';
import { EarTagIcon } from '@/components/domain/EarTagIcon';
import { EmptyState } from '@/components/ui/EmptyState';
import { FilterMenu, type FilterOption } from '@/components/ui/FilterMenu';
import { GlassToolbar, glassRoundClass } from '@/components/ui/GlassToolbar';
import { QueryState } from '@/components/ui/QueryState';
import {
  useAddEarTags,
  useEarTags,
  useReportFallenEarTag,
  useRetagEarTag,
  useWriteOffEarTag,
} from '@/hooks/queries/tenant/useEarTags';
import { useFarmSession } from '@/hooks/useFarmSession';
import { CarePanelHeader } from '@/modules/tenant/lots/components/CareDayPanel';
import { InventoryTabs } from '../components/InventoryTabs';
import { useDialogDraft } from '@/hooks/useDialogDraft';

// Kho · Mã tai: the ear tags the farm bought in or its cows came with, one row each, in six states: free; being issued
// (held by an intake, grouped under it with how far it got); worn by a cow in the herd; to be put back (fell off a cow
// still here); gone with its cow (sold or died, never handed out again); lost before any cow wore it. The owner adds a
// range bought in, writes a lost one off, reports a fallen one and marks it put back.

type Filter = 'all' | EarTagStatus;

const LOOK: Record<EarTagStatus, { label: string; tone: string; icon: typeof Tag }> = {
  FREE: {
    get label() {
      return t`Trống`;
    },
    tone: 'text-ink',
    icon: CircleDashed,
  },
  ISSUING: {
    get label() {
      return t`Đang cấp`;
    },
    tone: 'text-[#2563eb] dark:text-[#93c5fd]',
    icon: Hourglass,
  },
  ON_CATTLE: {
    get label() {
      return t`Đang đeo`;
    },
    tone: 'text-brand-ink',
    icon: CircleCheck,
  },
  NEEDS_REPLACEMENT: {
    get label() {
      return t`Cần cấp lại`;
    },
    tone: 'text-[#b45309] dark:text-[#fbbf24]',
    icon: TriangleAlert,
  },
  LEFT: {
    get label() {
      return t`Bò đã rời`;
    },
    tone: 'text-ink-muted',
    icon: LogOut,
  },
  LOST: {
    get label() {
      return t`Mất / hỏng`;
    },
    tone: 'text-danger',
    icon: Ban,
  },
};
const ORDER: EarTagStatus[] = ['FREE', 'ISSUING', 'ON_CATTLE', 'NEEDS_REPLACEMENT', 'LEFT', 'LOST'];
const GRID =
  'grid grid-cols-[minmax(88px,0.75fr)_minmax(108px,0.95fr)_minmax(88px,1fr)_minmax(96px,1fr)_minmax(104px,1.1fr)_minmax(84px,0.85fr)_84px_90px] items-center gap-3 text-center xl:gap-4';
const ROW_ACTION =
  'cursor-pointer rounded-lg border-0 bg-transparent px-2 py-1 text-[13px] font-semibold text-ink-muted hover:bg-surface-sunken disabled:cursor-not-allowed disabled:opacity-50';
const dayMonthYear = (iso: string) => `${iso.slice(8, 10)}/${iso.slice(5, 7)}/${iso.slice(0, 4)}`;

const EarTagsPage: React.FC = () => {
  const { t } = useLingui();
  const { role, currentFarm } = useFarmSession();
  const owner = role === 'FARM_OWNER';
  const stock = useEarTags();
  const writeOff = useWriteOffEarTag();
  const [filter, setFilter] = useState<Filter>('all');
  const [query, setQuery] = useState('');
  const [adding, setAdding] = useState(false);
  const [losing, setLosing] = useState<EarTag | null>(null);
  const [falling, setFalling] = useState<EarTag | null>(null);
  const fall = useReportFallenEarTag();
  const retag = useRetagEarTag();

  const counts = stock.data?.counts ?? {};
  const free = counts.FREE ?? 0;
  const needle = query.trim().toLocaleUpperCase('vi');
  const shown = useMemo(
    () =>
      (stock.data?.items ?? []).filter(
        (tag) =>
          (filter === 'all' || tag.status === filter) &&
          (!needle || tag.code.toLocaleUpperCase('vi').includes(needle)),
      ),
    [stock.data, filter, needle],
  );
  const options: FilterOption<Filter>[] = [
    { key: 'all', label: t`Tất cả thẻ`, icon: Layers, count: stock.data?.items.length ?? 0 },
    ...ORDER.map((s) => ({
      key: s,
      label: LOOK[s].label,
      icon: LOOK[s].icon,
      count: counts[s] ?? 0,
    })),
  ];
  const sub = t`${{ issuing: counts.ISSUING ?? 0 }} đang cấp · ${{ onCattle: counts.ON_CATTLE ?? 0 }} đang đeo · ${{ replacements: counts.NEEDS_REPLACEMENT ?? 0 }} cần cấp lại · ${{ retired: (counts.LEFT ?? 0) + (counts.LOST ?? 0) }} đã rời / mất`;
  // One band per intake issuing tags (the order's title, how far it got, the work to open), then the tags to put back,
  // those worn, the free ones, those gone with their cows and the lost; within a band the tags keep their code order.
  const bands = useMemo(() => {
    const byIntake = new Map<string, EarTag[]>();
    for (const tag of shown)
      if (tag.status === 'ISSUING' && tag.intakeTaskId)
        byIntake.set(tag.intakeTaskId, [...(byIntake.get(tag.intakeTaskId) ?? []), tag]);
    const only = (status: EarTagStatus) =>
      shown.filter((x) => x.status === status && !(status === 'ISSUING' && x.intakeTaskId));
    const plain = (key: string, dot: string, title: string, tags: EarTag[]) => ({
      key,
      dot,
      title,
      sub: '',
      task: null as string | null,
      tags,
    });
    return [
      ...[...byIntake.entries()].map(([task, tags]) => {
        const review = tags.some((x) => x.intakeStep === 'REVIEW');
        const done = tags.filter((x) => x.intakeStep !== 'WAITING').length;
        return {
          key: task,
          dot: review ? 'bg-[#b45309]' : 'bg-[#2563eb]',
          title: tags[0].intakeTitle ?? t`Phiếu nhập`,
          sub: review ? t`chờ bạn duyệt` : t`đang nhập ${done}/${{ tagCount: tags.length }}`,
          task: task as string | null,
          tags,
        };
      }),
      plain('replace', 'bg-[#b45309]', t`Cần cấp lại`, only('NEEDS_REPLACEMENT')),
      plain('on', 'bg-brand', t`Đang đeo`, only('ON_CATTLE')),
      plain('free', 'bg-ink', t`Trống`, [...only('FREE'), ...only('ISSUING')]),
      plain('left', 'bg-ink-placeholder', t`Bò đã rời`, only('LEFT')),
      plain('lost', 'bg-danger', t`Mất / hỏng`, only('LOST')),
    ].filter((b) => b.tags.length > 0);
  }, [shown, t]);

  return (
    <section
      aria-label={t`Mã tai`}
      className="relative isolate flex h-full min-h-0 flex-col bg-ground"
    >
      <h1 className="sr-only">
        <Trans>Mã tai</Trans>
      </h1>
      <div
        aria-hidden
        className={`${glassBackdropClass} pointer-events-none absolute inset-x-0 top-0 -z-10 h-[420px]`}
      />
      <InventoryTabs />
      <GlassToolbar
        label={t`Công cụ mã tai`}
        query={query}
        onQuery={setQuery}
        searchLabel={t`Tìm mã tai`}
        hidden={false}
        stuck={false}
        onReveal={() => undefined}
        filter={
          <FilterMenu
            variant="glass"
            label={t`Lọc thẻ`}
            value={filter}
            allKey="all"
            onChange={setFilter}
            options={options}
          />
        }
        actions={
          owner && (
            <ActionMenu
              label={t`Thiết lập mã tai`}
              icon={Settings}
              triggerClassName={glassRoundClass}
              items={[
                {
                  key: 'add',
                  label: t`Thêm thẻ`,
                  icon: Plus,
                  onSelect: () => setAdding(true),
                  primary: true,
                },
              ]}
            />
          )
        }
      />
      <QueryState
        isLoading={stock.isLoading}
        error={stock.error}
        onRetry={() => void stock.refetch()}
        isEmpty={!!stock.data && stock.data.items.length === 0}
        empty={{
          icon: <EarTagIcon className="h-7 w-7" />,
          title: t`Kho chưa có thẻ tai`,
          description: t`Thêm dải thẻ vừa mua để lúc nhập bò chọn thẻ trống.`,
          action: owner ? (
            <Button
              variant="brand"
              size="compact"
              onClick={() => setAdding(true)}
              icon={<Plus className="h-4 w-4" aria-hidden />}
            >
              {t`Thêm thẻ`}
            </Button>
          ) : undefined,
        }}
      >
        <div className="flex min-h-0 flex-1 flex-col px-4 pb-4">
          <div className={`${panelClass} flex min-h-0 flex-1 flex-col overflow-hidden bg-surface`}>
            <CarePanelHeader
              tile={<span className="text-[17px] tabular-nums">{free}</span>}
              title={t`Thẻ tai trống`}
              sub={sub}
            />
            <div className="min-h-0 flex-1 overflow-auto">
              <div className="min-w-[850px]">
                <div
                  className={`${GRID} sticky top-0 z-10 border-b border-line bg-surface px-4 py-2.5 text-[12.5px] font-semibold text-ink-muted xl:px-6`}
                >
                  <span>
                    <Trans>Mã tai</Trans>
                  </span>
                  <span>
                    <Trans>Trạng thái</Trans>
                  </span>
                  <span>
                    <Trans>Gắn cho</Trans>
                  </span>
                  <span>
                    <Trans>Trại</Trans>
                  </span>
                  <span>
                    <Trans>Lô</Trans>
                  </span>
                  <span>
                    <Trans>Chuồng</Trans>
                  </span>
                  <span>
                    <Trans>Nhập kho</Trans>
                  </span>
                  <span />
                </div>
                {bands.map((band) => (
                  <React.Fragment key={band.key}>
                    <div className="flex h-[34px] items-center gap-2 border-b border-line bg-surface-sunken px-4 text-[13.5px] xl:px-6">
                      <span className={`h-2 w-2 rounded-full ${band.dot}`} aria-hidden />
                      <strong className="text-ink">{band.title}</strong>
                      <span className="text-ink-muted">
                        {band.sub
                          ? `· ${band.sub}`
                          : `· ${t`${{ bandCount: band.tags.length }} thẻ`}`}
                      </span>
                      {band.task && owner && (
                        <Link
                          to={`/app/approvals?id=${band.task}`}
                          className="ml-auto font-bold text-brand-ink no-underline"
                        >
                          <Trans>Mở việc ›</Trans>
                        </Link>
                      )}
                    </div>
                    {band.tags.map((tag) => {
                      const look = LOOK[tag.status];
                      const Icon = look.icon;
                      // Farm and lot only for a tag a cow wears or wore; a free tag leaves them empty.
                      const worn =
                        tag.status === 'ON_CATTLE' ||
                        tag.status === 'NEEDS_REPLACEMENT' ||
                        tag.status === 'LEFT';
                      return (
                        <div
                          key={tag.id}
                          className={`${GRID} min-h-[48px] border-b border-line px-4 py-2 xl:px-6`}
                        >
                          <span className="flex min-w-0 items-center justify-center gap-2">
                            <EarTagIcon />
                            <strong className="whitespace-nowrap text-[15px] text-ink tabular-nums">
                              {tag.code}
                            </strong>
                          </span>
                          <span
                            className={`flex min-w-0 items-center justify-center gap-1.5 text-[14px] font-semibold ${look.tone}`}
                          >
                            <Icon className="h-4 w-4 shrink-0" aria-hidden />
                            <span
                              className="truncate"
                              title={tag.lostNote ?? tag.fellNote ?? undefined}
                            >
                              {look.label}
                            </span>
                          </span>
                          <span className="truncate text-[14px] text-ink-muted">
                            {worn ? (
                              tag.cattleId ? (
                                <Link
                                  to={`/app/cattle/${tag.cattleId}`}
                                  className="text-ink no-underline hover:underline"
                                >
                                  {t`Bò ${{ tagCode: tag.code }}`}
                                </Link>
                              ) : null
                            ) : tag.status === 'LOST' ? (
                              tag.lostNote
                            ) : tag.weightKg != null ? (
                              <>
                                {`${tag.weightKg.toLocaleString('vi-VN')} kg · `}
                                <span
                                  className={
                                    tag.healthy === false ? 'font-semibold text-danger' : ''
                                  }
                                >
                                  {tag.healthy === false ? t`Có triệu chứng` : t`Khoẻ`}
                                </span>
                              </>
                            ) : null}
                          </span>
                          <span className="truncate text-[14px] text-ink-muted">
                            {worn ? currentFarm?.name : null}
                          </span>
                          <span className="truncate text-[14px] text-ink-muted">
                            {worn ? tag.lotName : null}
                          </span>
                          <span className="truncate text-[14px] text-ink-muted">
                            {tag.barnName}
                          </span>
                          <span className="text-[13.5px] text-ink-muted tabular-nums">
                            {dayMonthYear(tag.createdAt)}
                          </span>
                          <span className="text-right">
                            {owner && tag.status === 'FREE' && (
                              <button
                                type="button"
                                onClick={() => setLosing(tag)}
                                className={`${ROW_ACTION} hover:text-danger`}
                              >
                                <Trans>Báo mất</Trans>
                              </button>
                            )}
                            {owner && tag.status === 'ON_CATTLE' && (
                              <button
                                type="button"
                                onClick={() => setFalling(tag)}
                                className={`${ROW_ACTION} hover:text-[#b45309]`}
                              >
                                <Trans>Báo rơi</Trans>
                              </button>
                            )}
                            {owner && tag.status === 'NEEDS_REPLACEMENT' && (
                              <button
                                type="button"
                                disabled={retag.isPending}
                                onClick={() => retag.mutate(tag.id)}
                                className={`${ROW_ACTION} text-brand-ink`}
                              >
                                <Trans>Đã bấm lại</Trans>
                              </button>
                            )}
                          </span>
                        </div>
                      );
                    })}
                  </React.Fragment>
                ))}
                {shown.length === 0 && (
                  <div className="p-8">
                    <EmptyState
                      icon={<EarTagIcon className="h-6 w-6" />}
                      title={t`Không có thẻ nào khớp`}
                      description={t`Thử mã khác, hoặc bỏ bộ lọc.`}
                    />
                  </div>
                )}
              </div>
            </div>
          </div>
        </div>
      </QueryState>

      {adding && <AddTagsDialog onClose={() => setAdding(false)} />}
      {losing && (
        <ConfirmDialog
          title={t`Báo mất thẻ ${{ lostCode: losing.code }}`}
          body={t`Thẻ sẽ không được cấp cho bò nào nữa.`}
          confirm={t`Báo mất`}
          danger
          onConfirm={() => writeOff.mutate({ id: losing.id, note: null })}
          onClose={() => setLosing(null)}
        />
      )}
      {falling && (
        <ConfirmDialog
          title={t`Báo rơi thẻ ${{ removedCode: falling.code }}`}
          body={t`Con bò vẫn giữ mã này. Bấm lại thẻ cùng số cho nó, rồi chọn “Đã bấm lại”.`}
          confirm={t`Báo rơi`}
          onConfirm={() => fall.mutate({ id: falling.id, note: null })}
          onClose={() => setFalling(null)}
        />
      )}
    </section>
  );
};

/** A run of tags bought in: a prefix and a number range (kept at the width typed, SC-28011 → SC-28020). */
// A tag code is the prefix and a zero-padded number; the server checks the same shape.
const PREFIX = /^[A-Z0-9][A-Z0-9-]{0,19}$/;
const MAX_TAGS = 500;
const BAD = 'ring-2 ring-danger';

const AddTagsDialog: React.FC<{ onClose: () => void }> = ({ onClose }) => {
  const { t } = useLingui();
  const draft = useDialogDraft('ear-tags-add');
  const add = useAddEarTags();
  const stock = useEarTags();
  const [prefix, setPrefix] = draft.useField('prefix', 'SC-');
  const [from, setFrom] = draft.useField('from', '28011');
  const [to, setTo] = draft.useField('to', '28020');
  const a = Number(from);
  const b = Number(to);
  // One rule broken at a time, on the field it belongs to; the range only counts once every rule holds.
  const problem: { field: 'prefix' | 'from' | 'to'; text: string } | null = !PREFIX.test(prefix)
    ? {
        field: 'prefix',
        text: t`Tiền tố 1–20 ký tự: chữ in hoa, số hoặc gạch ngang, bắt đầu bằng chữ hoặc số.`,
      }
    : from === '' || to === ''
      ? { field: from === '' ? 'from' : 'to', text: t`Nhập đủ số đầu và số cuối.` }
      : from.length !== to.length
        ? { field: 'to', text: t`Số đầu và số cuối phải cùng số chữ số, ví dụ 0001 → 0100.` }
        : b < a
          ? { field: 'to', text: t`Số cuối phải lớn hơn hoặc bằng số đầu.` }
          : b - a >= MAX_TAGS
            ? { field: 'to', text: t`Tối đa ${MAX_TAGS} thẻ một lần.` }
            : prefix.length + from.length > 80
              ? { field: 'prefix', text: t`Mã thẻ dài quá 80 ký tự.` }
              : null;
  const codes = problem
    ? []
    : Array.from(
        { length: b - a + 1 },
        (_, i) => `${prefix}${String(a + i).padStart(from.length, '0')}`,
      );
  const known = new Set((stock.data?.items ?? []).map((x) => x.code));
  const already = codes.filter((c) => known.has(c)).length;
  const fresh = codes.length - already;
  const valid = !problem && fresh > 0;
  const first = codes[0];
  const last = codes[codes.length - 1];
  const field =
    'h-10 w-full rounded-[10px] border-0 bg-surface-sunken px-3 text-[15px] text-ink outline-none focus-visible:outline-2 focus-visible:outline-focus';

  return (
    <Dialog
      title={t`Thêm thẻ tai`}
      onClose={onClose}
      width="440px"
      tone="plain"
      footer={
        <div className="flex w-full flex-col gap-2">
          {add.data && (
            <p className="m-0 text-[13px] font-semibold text-brand-ink">{t`Đã thêm ${{ added: add.data.added }} thẻ.`}</p>
          )}
          {add.isError && (
            <p role="alert" className="m-0 text-[13px] font-semibold text-danger">
              {t`Chưa thêm được. Thử lại.`}
            </p>
          )}
          <button
            type="button"
            disabled={!valid || add.isPending}
            onClick={() =>
              add.mutate(codes, {
                onSuccess: () => {
                  draft.clear();
                  document.querySelector<HTMLDialogElement>('dialog[open]')?.close();
                },
              })
            }
            className="inline-flex h-12 w-full cursor-pointer items-center justify-center rounded-xl border-0 bg-brand px-4 text-[15px] font-bold text-on-brand hover:bg-brand-hover disabled:cursor-not-allowed disabled:opacity-50"
          >
            {add.isPending
              ? t`Đang thêm…`
              : valid
                ? t`Thêm ${fresh} thẻ mới`
                : problem
                  ? t`Nhập dải số hợp lệ`
                  : t`Cả dải đã có trong kho`}
          </button>
        </div>
      }
    >
      <div className="grid grid-cols-3 gap-3">
        <label className="flex flex-col gap-1.5">
          <span className="text-[13px] font-semibold text-ink-muted">
            <Trans>Tiền tố</Trans>
          </span>
          <input
            value={prefix}
            placeholder={t`Nhập tiền tố`}
            maxLength={20}
            autoCapitalize="characters"
            spellCheck={false}
            aria-invalid={problem?.field === 'prefix'}
            onChange={(e) => setPrefix(e.target.value.toUpperCase().replace(/[^A-Z0-9-]/g, ''))}
            className={`${field} ${problem?.field === 'prefix' ? BAD : ''}`}
          />
        </label>
        <label className="flex flex-col gap-1.5">
          <span className="text-[13px] font-semibold text-ink-muted">
            <Trans>Từ số</Trans>
          </span>
          <input
            value={from}
            placeholder="0"
            inputMode="numeric"
            maxLength={8}
            aria-invalid={problem?.field === 'from'}
            onChange={(e) => setFrom(e.target.value.replace(/\D/g, ''))}
            className={`${field} tabular-nums ${problem?.field === 'from' ? BAD : ''}`}
          />
        </label>
        <label className="flex flex-col gap-1.5">
          <span className="text-[13px] font-semibold text-ink-muted">
            <Trans>Đến số</Trans>
          </span>
          <input
            value={to}
            placeholder="0"
            inputMode="numeric"
            maxLength={8}
            aria-invalid={problem?.field === 'to'}
            onChange={(e) => setTo(e.target.value.replace(/\D/g, ''))}
            className={`${field} tabular-nums ${problem?.field === 'to' ? BAD : ''}`}
          />
        </label>
      </div>
      <p
        role={problem ? 'alert' : undefined}
        className={`m-0 mt-4 text-[14px] tabular-nums ${problem ? 'font-semibold text-danger' : 'text-ink-muted'}`}
      >
        {problem ? (
          problem.text
        ) : (
          <>
            <strong className="text-ink">{first}</strong> →{' '}
            <strong className="text-ink">{last}</strong>
            {' · '}
            {already > 0
              ? t`${fresh} thẻ mới, ${already} mã đã có trong kho sẽ bỏ qua`
              : t`${{ codeCount: codes.length }} thẻ mới`}
          </>
        )}
      </p>
    </Dialog>
  );
};

export default EarTagsPage;
