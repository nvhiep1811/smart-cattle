import { useLingui, Trans } from '@lingui/react/macro';
import { t } from '@lingui/core/macro';
import React, { useMemo } from 'react';
import {
  BrainCircuit,
  CalendarDays,
  CircleCheck,
  Clock,
  ClipboardList,
  HeartPulse,
  Layers,
  Wallet,
  Warehouse,
  Eye,
  Gauge,
  List,
  LockKeyhole,
  MessagesSquare,
  ShieldCheck,
  Stethoscope,
  Timer,
  WandSparkles,
  X,
  type LucideIcon,
} from 'lucide-react';
import type { ConversationSummary, Proposal, ProposalSummary } from '@/api/tenant/agent';
import { useAiSettings } from '@/hooks/queries/tenant/useAgent';
import { useEntitlements } from '@/hooks/queries/tenant/useWorkers';
import {
  dayGroups,
  MODE_LABEL,
  PROPOSAL_TITLES,
  clockOf,
  countdown,
  dayGroup,
  proposalHeadline,
  proposalState,
  type Names,
} from '../agentLabels';
import { useNow } from '../useNow';
import { Mascot } from './MessageItem';
import { ModelSettings } from './ModelSettings';

export type PanelTab = 'activity' | 'abilities' | 'usage' | 'model';
type Tab = PanelTab;
const TABS: { id: Tab; label: string; icon: LucideIcon; owner?: boolean }[] = [
  {
    id: 'activity',
    get label() {
      return t`Hoạt động`;
    },
    icon: List,
  },
  {
    id: 'abilities',
    get label() {
      return t`Làm được gì`;
    },
    icon: ShieldCheck,
  },
  {
    id: 'usage',
    get label() {
      return t`Hạn mức tháng này`;
    },
    icon: Gauge,
  },
  {
    id: 'model',
    get label() {
      return t`Mô hình AI`;
    },
    icon: BrainCircuit,
    owner: true,
  },
];

/** What a question can look up (the read tools, grouped as a farmer thinks of them). */
const ASK: { icon: LucideIcon; label: string; owner?: boolean }[] = [
  {
    icon: Layers,
    get label() {
      return t`Đàn bò, tăng trọng`;
    },
  },
  {
    icon: Warehouse,
    get label() {
      return t`Chuồng, lô nuôi`;
    },
  },
  {
    icon: CalendarDays,
    get label() {
      return t`Lịch chăm sóc, tiêm, ăn`;
    },
  },
  {
    icon: HeartPulse,
    get label() {
      return t`Sổ bệnh, sức khoẻ`;
    },
  },
  {
    icon: ClipboardList,
    get label() {
      return t`Việc, ai đang rảnh`;
    },
  },
  {
    icon: Wallet,
    get label() {
      return t`Thu chi, bán bò`;
    },
    owner: true,
  },
];

/** Proposals by role: planning is the Owner's; anyone records what was done. */
const ACT_OWNER: Proposal['toolName'][] = [
  'work_task.create',
  'care_schedule.create',
  'feeding_schedule.create',
  'vaccination_schedule.create',
  'sale_plan.create',
  'cattle_movement.create',
];
const ACT_ALL: Proposal['toolName'][] = [
  'care_record.create',
  'feeding_log.create',
  'vaccination_record.create',
  'growth_record.create',
];

interface Activity {
  key: string;
  at: string;
  conversationId: string;
  icon: LucideIcon;
  tone: string;
  title: string;
  sub: string;
}

const TONE = {
  ask: 'text-brand-ink bg-[color-mix(in_srgb,var(--color-brand)_12%,var(--color-surface))]',
  wait: 'text-[#c2410c] bg-[#fff1e6] dark:bg-[#c2410c]/20 dark:text-[#fdba74]',
  done: 'text-brand-ink bg-[color-mix(in_srgb,var(--color-brand)_12%,var(--color-surface))]',
  off: 'text-ink-muted bg-surface-sunken',
};

/**
 * "Trợ lý trại" (design Assistant, right): the mascot and whether the assistant is on, then three views — what it
 * did (proposals and questions by day, each opening its conversation), its safety rules, and this month's use.
 */
export const AssistantPanel: React.FC<{
  conversations: ConversationSummary[];
  proposals: ProposalSummary[];
  names: Names;
  owner: boolean;
  tab: PanelTab;
  onTab: (tab: PanelTab) => void;
  onOpen: (conversationId: string) => void;
}> = ({ conversations, proposals, names, owner, tab, onTab: setTab, onOpen }) => {
  const { t } = useLingui();
  const entitlements = useEntitlements();
  const ai = useAiSettings(owner);
  const tabs = TABS.filter((t) => owner || !t.owner);
  const agent = entitlements.data?.aiUsage.meters.find((m) => m.meter === 'AGENT');
  const now = useNow(proposals.some((p) => p.proposal.confirmationStatus === 'PENDING'));

  const activity = useMemo(() => {
    const rows: Activity[] = proposals.map(({ proposal: p, createdAt, decidedAt }) => {
      const state = proposalState(p, now);
      const title = proposalHeadline(p, names);
      const left = countdown(p.expiresAt, now);
      const base = { key: p.proposalId, conversationId: p.conversationId, title };
      if (state === 'pending' || state === 'confirmed')
        return {
          ...base,
          at: createdAt,
          icon: Clock,
          tone: TONE.wait,
          sub:
            (state === 'pending' ? t`Chờ bạn xác nhận` : t`Chờ bạn tạo`) +
            (left ? t` · còn ${left}` : ''),
        };
      if (state === 'done')
        return {
          ...base,
          at: decidedAt ?? createdAt,
          icon: CircleCheck,
          tone: TONE.done,
          sub: t`Đã tạo`,
        };
      return {
        ...base,
        at: decidedAt ?? createdAt,
        icon: X,
        tone: TONE.off,
        sub: state === 'rejected' ? t`Bạn đã từ chối` : t`Hết hạn, quá 10 phút chưa xác nhận`,
      };
    });
    for (const c of conversations)
      if (c.title)
        rows.push({
          key: c.id,
          at: c.updatedAt,
          conversationId: c.id,
          icon: MessagesSquare,
          tone: TONE.ask,
          title: c.title,
          sub: t`Hội thoại`,
        });
    return rows.sort((a, b) => b.at.localeCompare(a.at)).slice(0, 40);
  }, [proposals, conversations, names, now, t]);

  const groups = dayGroups()
    .map((g) => ({
      g,
      rows: activity.filter((a) => dayGroup(a.at) === g),
    }))
    .filter((x) => x.rows.length);
  const on = !!entitlements.data && !entitlements.isError;

  return (
    <aside
      aria-label={t`Trợ lý trại`}
      className="flex min-h-0 flex-1 flex-col border-l border-line/60 bg-surface/75 backdrop-blur-xl"
    >
      <div className="flex shrink-0 flex-col items-center gap-1 px-5 pb-4 pt-6">
        <span className="rounded-full p-1.5 shadow-[0_0_28px_rgba(0,135,90,.22),0_0_0_1px_rgba(255,255,255,.6)] bg-white/40 backdrop-blur-md dark:shadow-[0_0_28px_rgba(16,185,129,.22),0_0_0_1px_rgba(255,255,255,.15)] dark:bg-white/[.06]">
          <Mascot size={84} />
        </span>
        <strong className="mt-2 text-[20px] font-extrabold tracking-[-0.01em] text-ink">
          <Trans>Trợ lý trại</Trans>
        </strong>
        <span className="inline-flex items-center gap-1.5 text-[13px] text-ink-muted">
          <span
            className={`h-2 w-2 rounded-full ${on ? 'bg-[#34c759]' : 'bg-line-strong'}`}
            aria-hidden
          />
          {entitlements.isLoading
            ? t`Đang kiểm tra…`
            : !on
              ? t`Chưa sẵn sàng`
              : ai.data
                ? t`${MODE_LABEL[ai.data.mode]} · Đang bật`
                : t`Đang bật`}
        </span>
      </div>

      <div
        role="tablist"
        aria-label="Xem"
        className={`mx-4 grid shrink-0 rounded-xl bg-surface-sunken/80 backdrop-blur-sm p-0.5 ring-1 ring-inset ring-black/[0.04] dark:bg-black/30 dark:ring-white/10 ${tabs.length === 4 ? 'grid-cols-4' : 'grid-cols-3'}`}
      >
        {tabs.map((t) => {
          const Icon = t.icon;
          const active = t.id === tab;
          return (
            <button
              key={t.id}
              type="button"
              role="tab"
              aria-selected={active}
              aria-label={t.label}
              title={t.label}
              onClick={() => setTab(t.id)}
              className={`inline-flex h-9 cursor-pointer items-center justify-center rounded-[9px] border-0 transition-all ${
                active
                  ? 'bg-surface text-ink shadow-[0_1px_2px_rgba(0,0,0,.08),0_0_0_1px_var(--color-line)] dark:bg-white/16 dark:text-white dark:shadow-[inset_0_1px_0_rgba(255,255,255,.2)]'
                  : 'bg-transparent text-ink-muted hover:text-ink dark:text-white/60 dark:hover:text-white'
              }`}
            >
              <Icon className="h-4 w-4" aria-hidden />
            </button>
          );
        })}
      </div>

      <div
        role="tabpanel"
        aria-label={tabs.find((t) => t.id === tab)?.label}
        className="min-h-0 flex-1 overflow-y-auto px-4 pb-6 pt-4"
      >
        {tab === 'activity' &&
          (groups.length === 0 ? (
            <p className="m-0 px-1 text-[13.5px] text-ink-muted">
              <Trans>Chưa có hoạt động nào.</Trans>
            </p>
          ) : (
            groups.map(({ g, rows }) => (
              <section key={g} className="mb-4">
                <h3 className="m-0 mb-1 px-1 text-[15px] font-bold text-ink">{g}</h3>
                <ul className="m-0 list-none p-0">
                  {rows.map((a) => {
                    const Icon = a.icon;
                    return (
                      <li key={a.key}>
                        <button
                          type="button"
                          onClick={() => onOpen(a.conversationId)}
                          className="flex w-full cursor-pointer items-start gap-3 rounded-xl border-0 bg-transparent px-1 py-2.5 text-left hover:bg-surface-sunken"
                        >
                          <span
                            className={`inline-flex h-8 w-8 shrink-0 items-center justify-center rounded-full ${a.tone}`}
                          >
                            <Icon className="h-4 w-4" aria-hidden />
                          </span>
                          <span className="flex min-w-0 flex-1 flex-col">
                            <strong className="truncate text-[14px] text-ink">{a.title}</strong>
                            <span className="truncate text-[12.5px] text-ink-muted tabular-nums">
                              {a.sub}
                            </span>
                            <span className="text-[12px] text-ink-muted tabular-nums">
                              {clockOf(a.at)}
                            </span>
                          </span>
                        </button>
                      </li>
                    );
                  })}
                </ul>
              </section>
            ))
          ))}

        {tab === 'abilities' && (
          <div className="flex flex-col gap-5">
            <section>
              <h3 className="m-0 mb-2 px-1 text-[15px] font-bold text-ink">
                <Trans>Hỏi được</Trans>
              </h3>
              <ul className="m-0 grid list-none grid-cols-2 gap-1.5 p-0">
                {ASK.filter((a) => owner || !a.owner).map((a) => {
                  const Icon = a.icon;
                  return (
                    <li
                      key={a.label}
                      className="flex items-center gap-2 rounded-[10px] bg-surface-sunken px-2.5 py-2 text-[12.5px] font-semibold leading-4 text-ink"
                    >
                      <Icon className="h-4 w-4 shrink-0 text-brand-ink" aria-hidden />
                      {a.label}
                    </li>
                  );
                })}
              </ul>
            </section>
            <section>
              <h3 className="m-0 mb-2 px-1 text-[15px] font-bold text-ink">
                <Trans>Chưa tra được</Trans>
              </h3>
              <span className="flex flex-wrap gap-1.5">
                {[t`Thông tin nhân viên`, t`Lọc theo một người`, t`Toàn bộ lịch sử`].map((t) => (
                  <span
                    key={t}
                    className="inline-flex h-7 items-center rounded-[8px] bg-surface-sunken px-2.5 text-[12.5px] font-semibold text-ink-muted"
                  >
                    {t}
                  </span>
                ))}
              </span>
            </section>
            <section>
              <h3 className="m-0 mb-2 px-1 text-[15px] font-bold text-ink">
                <Trans>Nhờ làm được</Trans>
              </h3>
              <span className="flex flex-wrap gap-1.5">
                {[...(owner ? ACT_OWNER : []), ...ACT_ALL].map((t) => (
                  <span
                    key={t}
                    className="inline-flex h-7 items-center gap-1 rounded-[8px] bg-[color-mix(in_srgb,var(--color-brand)_10%,var(--color-surface))] px-2.5 text-[12.5px] font-semibold text-brand-ink"
                  >
                    <WandSparkles className="h-3.5 w-3.5" aria-hidden />
                    {PROPOSAL_TITLES[t]}
                  </span>
                ))}
              </span>
            </section>
            <section>
              <h3 className="m-0 mb-1 px-1 text-[15px] font-bold text-ink">
                <Trans>Luôn cần bạn</Trans>
              </h3>
              <ul className="m-0 flex list-none flex-col p-0">
                {[
                  {
                    icon: WandSparkles,
                    text: t`Không tự làm: mọi việc là đề xuất, bạn bấm Xác nhận mới tạo.`,
                  },
                  { icon: Timer, text: t`Đề xuất hết hạn sau 10 phút.` },
                  { icon: Eye, text: t`Chỉ đọc dữ liệu bạn được xem trong trại này.` },
                  { icon: Stethoscope, text: t`Không chẩn đoán, không kê thuốc.` },
                  { icon: LockKeyhole, text: t`Đừng gõ mật khẩu, số thẻ vào khung chat.` },
                ].map((r) => {
                  const Icon = r.icon;
                  return (
                    <li key={r.text} className="flex items-start gap-3 px-1 py-1.5">
                      <span
                        className={`inline-flex h-7 w-7 shrink-0 items-center justify-center rounded-full ${TONE.ask}`}
                      >
                        <Icon className="h-3.5 w-3.5" aria-hidden />
                      </span>
                      <span className="pt-1 text-[13px] leading-5 text-ink">{r.text}</span>
                    </li>
                  );
                })}
              </ul>
            </section>
          </div>
        )}

        {tab === 'model' && owner && <ModelSettings />}

        {tab === 'usage' && (
          <div className="flex flex-col gap-3 px-1">
            {agent ? (
              <>
                <span className="flex items-baseline gap-1.5">
                  <strong className="text-[34px] font-bold leading-10 tracking-[-0.02em] text-ink tabular-nums">
                    {agent.used}
                  </strong>
                  <span className="text-[14px] text-ink-muted">
                    {agent.limit != null ? t`/ ${agent.limit} lượt` : t`lượt tháng này`}
                  </span>
                </span>
                {agent.limit != null && (
                  <span
                    className="block h-2 overflow-hidden rounded-full bg-surface-sunken"
                    aria-hidden
                  >
                    <span
                      className={`block h-full rounded-full ${agent.remaining === 0 ? 'bg-[#d70015]' : 'bg-brand'}`}
                      style={{
                        width: `${Math.min(100, ((agent.used + agent.reserved) / Math.max(1, agent.limit)) * 100)}%`,
                      }}
                    />
                  </span>
                )}
                <dl className="m-0 grid grid-cols-[1fr_auto] gap-y-2 text-[13.5px]">
                  <dt className="text-ink-muted">
                    <Trans>Còn lại</Trans>
                  </dt>
                  <dd className="m-0 font-semibold text-ink tabular-nums">
                    {agent.remaining != null ? t`${agent.remaining} lượt` : t`Không giới hạn`}
                  </dd>
                  <dt className="text-ink-muted">
                    <Trans>Đang xử lý</Trans>
                  </dt>
                  <dd className="m-0 font-semibold text-ink tabular-nums">{agent.reserved}</dd>
                  <dt className="text-ink-muted">
                    <Trans>Làm mới</Trans>
                  </dt>
                  <dd className="m-0 font-semibold text-ink tabular-nums">
                    {new Date(entitlements.data!.aiUsage.period.end).toLocaleDateString('vi-VN')}
                  </dd>
                </dl>
                <p className="m-0 text-[12.5px] leading-5 text-ink-muted">
                  <Trans>
                    Mỗi câu hỏi hoặc đề xuất tính một lượt cho cả trại. Hỏi lại cùng câu khi mạng
                    lỗi không tính thêm.
                  </Trans>
                </p>
              </>
            ) : (
              <p className="m-0 text-[13.5px] text-ink-muted">
                {entitlements.isLoading ? t`Đang tải…` : t`Chưa đọc được hạn mức.`}
              </p>
            )}
          </div>
        )}
      </div>
    </aside>
  );
};
