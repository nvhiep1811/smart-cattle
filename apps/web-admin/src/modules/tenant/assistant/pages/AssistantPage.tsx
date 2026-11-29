import { useLingui, Trans } from '@lingui/react/macro';
import { t as tr } from '@lingui/core/macro';
import React, { useEffect, useMemo, useRef, useState } from 'react';
import {
  CalendarClock,
  ClipboardList,
  HeartPulse,
  Loader2,
  PanelLeft,
  RotateCcw,
  Scale,
  Search,
  SquarePen,
  Tag,
  TriangleAlert,
  Warehouse,
  type LucideIcon,
} from 'lucide-react';
import { useSearchParams } from 'react-router-dom';
import { ApiError } from '@/api/http';
import { newAiKey, type AgentMessage, type Proposal } from '@/api/tenant/agent';
import { useAuth } from '@/hooks/useAuth';
import { useFarmSession } from '@/hooks/useFarmSession';
import {
  useConversation,
  useConversations,
  useCreateConversation,
  useProposals,
  useSendToAgent,
  type SendMode,
} from '@/hooks/queries/tenant/useAgent';
import { useBarnHerd, useBarnOverview } from '@/hooks/queries/tenant/useBarns';
import { useInventory } from '@/hooks/queries/tenant/useInventory';
import { useWorkers } from '@/hooks/queries/tenant/useWorkers';
import { nameOf } from '@/modules/tenant/staff/staffLabels';
import { dayGroups, dayGroup, withAnswer, type Names } from '../agentLabels';
import { AssistantPanel, type PanelTab } from '../components/AssistantPanel';
import { glassBackdropClass, glassCardClass } from '@/components/ui/classes';
import { Composer, type Person, type Suggestion } from '../components/Composer';
import { AssistantMessage, AssistantTurn, Mascot, UserBubble } from '../components/MessageItem';

interface Pending {
  conversationId: string;
  content: string;
  mode: SendMode;
  /** Kept for "Thử lại", so a retry replays instead of asking the model twice. */
  key: string;
  error: string | null;
}

const failText = (e: unknown) => {
  if (e instanceof ApiError) {
    if (e.code === 'AI_REQUEST_IN_PROGRESS')
      return tr`Trợ lý còn đang trả lời câu trước. Đợi vài giây rồi thử lại.`;
    if (e.code === 'FEATURE_NOT_INCLUDED') return tr`Gói hiện tại của trại chưa có Trợ lý AI.`;
    if (e.status === 429) return tr`Hỏi hơi nhanh, đợi một chút rồi thử lại.`;
    if (e.status === 503) return tr`Trợ lý tạm thời không phản hồi. Thử lại sau ít phút.`;
    if (e.status === 400) return tr`Câu này chưa gửi được. Bỏ mật khẩu, số thẻ hoặc rút gọn lại.`;
    if (e.status === 409) return tr`Hội thoại đã đầy hoặc câu này vừa được gửi. Mở hội thoại mới.`;
  }
  return tr`Chưa gửi được. Kiểm tra mạng rồi thử lại.`;
};

const greeting = () => {
  const h = new Date().getHours();
  return h < 11
    ? tr`Chào buổi sáng`
    : h < 14
      ? tr`Chào buổi trưa`
      : h < 18
        ? tr`Chào buổi chiều`
        : tr`Chào buổi tối`;
};

const pad = (n: number) => String(n).padStart(2, '0');
/** A day from today as "02/11/2026" (dates the assistant reads in Vietnamese order) and "2026-11-02". */
const dayFrom = (offset: number) => {
  const d = new Date();
  d.setDate(d.getDate() + offset);
  return {
    vi: `${pad(d.getDate())}/${pad(d.getMonth() + 1)}/${d.getFullYear()}`,
    iso: `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`,
  };
};

const UUID = /(thành viên )?\b([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})\b/gi;

const escape = (s: string) => s.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');

/**
 * The text a request is sent as. Every farm member named in it — picked after "@", typed or pasted, with or without
 * the "@" — becomes the member id the assistant needs to assign work ("thành viên <id>"), and "hôm nay", "ngày mai",
 * "ngày kia" become the dates the assistant reads (it never guesses a relative day).
 */
const toServer = (text: string, people: Person[]) =>
  [...people]
    .sort((a, b) => b.name.length - a.name.length)
    .reduce(
      (acc, p) =>
        acc.replace(
          new RegExp(`@?${escape(p.name.normalize('NFC'))}`, 'giu'),
          // eslint-disable-next-line lingui/no-unlocalized-strings -- the server's mention syntax
          `thành viên ${p.id}`,
        ),
      text.normalize('NFC'),
    )
    .replace(/hôm nay/giu, dayFrom(0).iso)
    .replace(/ngày mai/giu, dayFrom(1).iso)
    .replace(/ngày (kia|mốt)/giu, dayFrom(2).iso);

/** And back: a stored question shows the person's name, never their id. */
const forReader = (text: string, people: Map<string, string>) =>
  text.replace(UUID, (all, _lead, id: string) => {
    const name = people.get(id.toLowerCase());
    return name ? `@${name}` : all;
  });

/** Each assistant turn with the proposal stored with it: the turn saved closest in time (within 3 s). */
const pairProposals = (
  messages: AgentMessage[],
  proposals: Proposal[],
  times: Map<string, string>,
) => {
  const byMessage = new Map<string, Proposal>();
  const turns = messages.filter((m) => m.role === 'ASSISTANT' && !m.kind);
  for (const p of proposals) {
    const t = new Date(times.get(p.proposalId) ?? 0).getTime();
    let best: AgentMessage | null = null;
    let gap = 3000;
    for (const m of turns) {
      const d = Math.abs(new Date(m.createdAt).getTime() - t);
      if (d < gap && !byMessage.has(m.id)) {
        best = m;
        gap = d;
      }
    }
    if (best) byMessage.set(best.id, p);
  }
  return byMessage;
};

/**
 * "Trợ lý trại" (design Assistant / AssistantLookup): conversations by day on the left, the chat in the middle —
 * questions answered from the farm's records, "Nhờ làm" requests turned into proposals to confirm — and on the
 * right what the assistant did, its rules and this month's use.
 */
const AssistantPage: React.FC = () => {
  const { t: tr } = useLingui();
  const { user } = useAuth();
  const { currentFarm, role } = useFarmSession();
  const owner = role === 'FARM_OWNER';
  const [params, setParams] = useSearchParams();
  const current = params.get('c');
  const [listOpen, setListOpen] = useState(true);
  const [query, setQuery] = useState('');
  const [text, setText] = useState('');
  const [mode, setMode] = useState<SendMode>('ask');
  const [focusKey, setFocusKey] = useState(0);
  const [pending, setPending] = useState<Pending | null>(null);
  const [mentions, setMentions] = useState<Person[]>([]);
  const [panelTab, setPanelTab] = useState<PanelTab>('activity');
  const mention = (p: Person) =>
    setMentions((list) => (list.some((x) => x.id === p.id) ? list : [...list, p]));

  const conversations = useConversations();
  const conversation = useConversation(current);
  const proposals = useProposals();
  const create = useCreateConversation();
  const send = useSendToAgent();

  const herd = useBarnHerd();
  const overview = useBarnOverview();
  const workers = useWorkers();
  const stock = useInventory(owner);
  const names = useMemo<Names>(
    () => ({
      cattle: new Map((herd.data?.cattle ?? []).map((c) => [c.id, c.code] as const)),
      lots: new Map(
        (herd.data?.lots ?? []).flatMap((l) => (l.id ? [[l.id, l.name ?? tr`Lô`] as const] : [])),
      ),
      barns: new Map((overview.data?.barns ?? []).map((b) => [b.id, b.name] as const)),
      people: new Map(
        (workers.data?.items ?? []).map((w) => [w.id, w.farmDisplayName || nameOf(w)] as const),
      ),
      feeds: new Map(
        (stock.data ?? []).filter((i) => i.kind === 'FEED').map((i) => [i.itemId, i.name] as const),
      ),
      feedUnits: new Map(
        (stock.data ?? []).filter((i) => i.kind === 'FEED').map((i) => [i.itemId, i.unit] as const),
      ),
    }),
    [herd.data, overview.data, workers.data, stock.data, tr],
  );

  const people = useMemo<Person[]>(
    () =>
      (workers.data?.items ?? [])
        .filter((w) => w.status === 'ACTIVE' && !w.invitationPending)
        .map((w) => ({ id: w.id, name: w.farmDisplayName || nameOf(w) })),
    [workers.data],
  );
  const list = useMemo(() => conversations.data?.items ?? [], [conversations.data]);
  const allProposals = useMemo(() => proposals.data?.items ?? [], [proposals.data]);
  const waiting = useMemo(
    () =>
      new Set(
        allProposals
          .filter(
            (p) =>
              p.proposal.confirmationStatus === 'PENDING' &&
              p.proposal.executionStatus === 'NOT_EXECUTED' &&
              new Date(p.proposal.expiresAt).getTime() > new Date(p.createdAt).getTime(),
          )
          .map((p) => p.proposal.conversationId),
      ),
    [allProposals],
  );
  const shownList = useMemo(() => {
    const q = query.trim().toLowerCase();
    return q ? list.filter((c) => (c.title ?? '').toLowerCase().includes(q)) : list;
  }, [list, query]);

  const messages = useMemo(() => conversation.data?.messages ?? [], [conversation.data]);
  const paired = useMemo(() => {
    const mine = allProposals.filter((p) => p.proposal.conversationId === current);
    return pairProposals(
      messages,
      mine.map((p) => p.proposal),
      new Map(mine.map((p) => [p.proposal.proposalId, p.createdAt] as const)),
    );
  }, [messages, allProposals, current]);
  const title = (() => {
    const t = list.find((c) => c.id === current)?.title;
    return t ? forReader(t, names.people) : current ? tr`Hội thoại` : tr`Hội thoại mới`;
  })();
  const pendingHere = pending && pending.conversationId === current ? pending : null;

  // Keeps the newest turn in view.
  const end = useRef<HTMLDivElement>(null);
  useEffect(() => {
    end.current?.scrollIntoView({ block: 'end' });
  }, [messages.length, pendingHere?.content, pendingHere?.error, current]);

  const open = (id: string | null) => {
    setParams(id ? { c: id } : {});
    setFocusKey((k) => k + 1);
  };

  const run = async (p: Pending) => {
    setPending({ ...p, error: null });
    try {
      await send.mutateAsync(p);
      setPending(null);
    } catch (e) {
      setPending({ ...p, error: failText(e) });
    }
  };

  const submit = async (content: string, asked: SendMode) => {
    // Giving work is a request whichever tab it was typed in.
    const how: SendMode = asked === 'ask' && /giao (việc|cho)/iu.test(content) ? 'act' : asked;
    if (how !== mode) setMode(how);
    const body =
      how === 'act'
        ? toServer(content.trim(), [...mentions, ...people])
        : mentions.reduce((t, p) => t.split(`@${p.name}`).join(p.name), content.trim());
    if (!body || send.isPending || create.isPending) return;
    let id = current;
    if (!id) {
      try {
        id = (await create.mutateAsync()).id;
      } catch (e) {
        setPending({ conversationId: '', content: body, mode: how, key: '', error: failText(e) });
        return;
      }
      setParams({ c: id });
    }
    setText('');
    await run({ conversationId: id, content: body, mode: how, key: newAiKey(), error: null });
  };

  // A quick answer completes the last request: "<request> ngày 12/10/2026".
  const lastUser = [...messages].reverse().find((m) => m.role === 'USER');
  const last = messages.at(-1);
  const answer =
    last && last.role === 'ASSISTANT' && lastUser && !pendingHere
      ? (addition: string) =>
          submit(withAnswer(lastUser.content, addition), last.kind ? 'ask' : 'act')
      : undefined;

  const cow = herd.data?.cattle[0]?.code ?? 'SC-26001';
  const availableBarn = overview.data?.barns[0]?.name;
  const barn = availableBarn ?? tr`chuồng A`;
  const feedName = stock.data?.find((item) => item.kind === 'FEED' && item.unit === 'kg')?.name;
  const person = people[0];
  const next = dayFrom(1);
  const today = dayFrom(0);
  type Card = Suggestion & { icon: LucideIcon; tone: string };
  const ask: Card[] = [
    { mode: 'ask', text: tr`Bò ${cow} đang thế nào?`, icon: Tag, tone: '#0f766e' },
    { mode: 'ask', text: tr`${barn} đang nuôi bao nhiêu con?`, icon: Warehouse, tone: '#c2410c' },
    { mode: 'ask', text: tr`Tình hình sức khoẻ đàn tháng này`, icon: HeartPulse, tone: '#7c3aed' },
  ];
  // Phrased the way the assistant can ground every field: who, what, exact start, end and duration.
  const weigh: Card = {
    mode: 'act',
    text: tr`Ghi nhận cân bò ${cow} lúc ${today.iso} 07:00 khối lượng 320 kg`,
    icon: Scale,
    tone: '#c2410c',
  };
  const plan: Card[] = [
    {
      mode: 'act',
      text: tr`Lên lịch vệ sinh chuồng cho ${cow} ngày ${next.vi} lúc 08:30 trong 30 phút`,
      icon: CalendarClock,
      tone: '#7c3aed',
    },
    person
      ? {
          mode: 'act',
          text: tr`Giao việc Dọn máng ăn cho @${person.name} bắt đầu ${next.iso} 07:00, hạn ${next.iso} 07:45, bận đến ${next.iso} 07:45`,
          mentions: [person],
          icon: ClipboardList,
          tone: '#0369a1',
        }
      : weigh,
    weigh,
  ];
  const record: Card[] = [
    weigh,
    {
      mode: 'act',
      text: tr`Ghi nhận chăm sóc bò ${cow} lúc ${today.iso} 07:00 nội dung kiểm tra móng, kết quả bình thường`,
      icon: CalendarClock,
      tone: '#7c3aed',
    },
  ];
  if (availableBarn && feedName) {
    plan.push({
      mode: 'act',
      text: tr`Lên lịch cho ${availableBarn} ăn 2,5 kg ${feedName} một lần lúc 08:00 ngày ${next.vi}, trong 30 phút`,
      icon: CalendarClock,
      tone: '#0369a1',
    });
  }
  const act = owner ? plan.filter((c, i, all) => all.indexOf(c) === i) : record;
  const suggestions = [...ask, ...act];
  const pick = (s: Suggestion) => {
    s.mentions?.forEach(mention);
    setMode(s.mode);
    setText(s.text);
    setFocusKey((k) => k + 1);
  };

  const busy = send.isPending || create.isPending;
  const composer = (
    <Composer
      value={text}
      onChange={setText}
      mode={mode}
      onMode={setMode}
      onSend={() => void submit(text, mode)}
      busy={busy}
      suggestions={suggestions}
      people={people}
      onMention={mention}
      focusKey={focusKey}
    />
  );
  const firstName = user?.fullName.trim().split(/\s+/).at(-1) ?? '';
  const empty = !current || (conversation.isSuccess && messages.length === 0 && !pendingHere);

  return (
    <section
      aria-label={tr`Trợ lý trại`}
      className={`grid h-full min-h-0 grid-rows-[minmax(0,1fr)] bg-ground ${
        listOpen
          ? 'lg:grid-cols-[248px_minmax(0,1fr)] xl:grid-cols-[248px_minmax(0,1fr)_320px]'
          : 'xl:grid-cols-[minmax(0,1fr)_320px]'
      }`}
    >
      <h1 className="sr-only">
        <Trans>Trợ lý trại</Trans>
      </h1>

      {listOpen && (
        <nav
          aria-label={tr`Hội thoại`}
          className="hidden min-h-0 flex-col border-r border-line/60 bg-surface/75 backdrop-blur-xl lg:flex"
        >
          <div className="flex shrink-0 items-center gap-2 px-3 pb-2 pt-4">
            <label className="flex h-10 min-w-0 flex-1 items-center gap-2 rounded-xl bg-surface-sunken/80 backdrop-blur-sm px-3 text-ink-muted ring-1 ring-inset ring-transparent focus-within:ring-1.5 focus-within:ring-brand focus-within:bg-surface">
              <Search className="h-4 w-4 shrink-0" aria-hidden />
              <input
                value={query}
                onChange={(e) => setQuery(e.target.value)}
                placeholder={tr`Tìm hội thoại`}
                aria-label={tr`Tìm hội thoại`}
                className="min-w-0 flex-1 border-0 bg-transparent text-[14px] text-ink outline-none placeholder:text-ink-muted"
              />
            </label>
            <button
              type="button"
              onClick={() => open(null)}
              aria-label={tr`Hội thoại mới`}
              title={tr`Hội thoại mới`}
              className="inline-flex h-10 w-10 shrink-0 cursor-pointer items-center justify-center rounded-xl border-0 bg-transparent text-ink-muted hover:bg-surface-sunken hover:text-ink"
            >
              <SquarePen className="h-[18px] w-[18px]" aria-hidden />
            </button>
          </div>
          <div className="min-h-0 flex-1 overflow-y-auto px-2 pb-4">
            {conversations.isLoading && (
              <p className="m-0 px-3 py-2 text-[13.5px] text-ink-muted">
                <Trans>Đang tải…</Trans>
              </p>
            )}
            {!conversations.isLoading && shownList.length === 0 && (
              <p className="m-0 px-3 py-2 text-[13.5px] text-ink-muted">
                {query ? tr`Không có hội thoại khớp.` : tr`Chưa có hội thoại nào.`}
              </p>
            )}
            {dayGroups().map((g) => {
              const rows = shownList.filter((c) => dayGroup(c.updatedAt) === g);
              if (!rows.length) return null;
              return (
                <section key={g} className="mt-2">
                  <h2 className="m-0 px-3 pb-1 pt-2 text-[13px] font-semibold text-ink-muted">
                    {g}
                  </h2>
                  <ul className="m-0 list-none p-0">
                    {rows.map((c) => {
                      const active = c.id === current;
                      return (
                        <li key={c.id}>
                          <button
                            type="button"
                            onClick={() => open(c.id)}
                            aria-current={active ? 'page' : undefined}
                            className={`flex h-10 w-full cursor-pointer items-center gap-2 rounded-[10px] border-0 px-3 text-left text-[14px] ${
                              active
                                ? 'bg-[color-mix(in_srgb,var(--color-brand)_11%,var(--color-surface))] font-bold text-ink'
                                : 'bg-transparent text-ink hover:bg-surface-sunken'
                            }`}
                          >
                            <span className="min-w-0 flex-1 truncate">
                              {c.title ? forReader(c.title, names.people) : tr`Hội thoại trống`}
                            </span>
                            {waiting.has(c.id) && (
                              <span
                                className="h-2 w-2 shrink-0 rounded-full bg-[#c2410c]"
                                title={tr`Có đề xuất chờ bạn xác nhận`}
                              />
                            )}
                          </button>
                        </li>
                      );
                    })}
                  </ul>
                </section>
              );
            })}
          </div>
        </nav>
      )}

      <div className="flex min-h-0 min-w-0 flex-1 flex-col">
        <header className="flex h-14 shrink-0 items-center gap-3 border-b border-line/60 bg-surface/60 backdrop-blur-md px-4">
          <button
            type="button"
            onClick={() => setListOpen((v) => !v)}
            aria-label={listOpen ? tr`Ẩn danh sách hội thoại` : tr`Hiện danh sách hội thoại`}
            aria-pressed={listOpen}
            className="hidden h-9 w-9 cursor-pointer items-center justify-center rounded-[9px] border-0 bg-transparent text-ink-muted hover:bg-surface-sunken hover:text-ink lg:inline-flex"
          >
            <PanelLeft className="h-[18px] w-[18px]" aria-hidden />
          </button>
          <strong className="min-w-0 flex-1 truncate text-[16px] text-ink">{title}</strong>
          {current && (
            <button
              type="button"
              onClick={() => open(null)}
              aria-label={tr`Hội thoại mới`}
              title={tr`Hội thoại mới`}
              className="inline-flex h-9 w-9 cursor-pointer items-center justify-center rounded-[9px] border-0 bg-transparent text-ink-muted hover:bg-surface-sunken hover:text-ink lg:hidden"
            >
              <SquarePen className="h-[18px] w-[18px]" aria-hidden />
            </button>
          )}
        </header>

        {empty && !pendingHere ? (
          <div className="relative min-h-0 flex-1 overflow-y-auto">
            <div
              aria-hidden
              className={`${glassBackdropClass} pointer-events-none absolute inset-x-0 top-0 h-[460px] opacity-80`}
            />
            <div className="relative mx-auto flex w-full max-w-[620px] flex-col items-center px-4 pb-10 pt-[min(10vh,96px)]">
              <span className="rounded-full p-1.5 shadow-[0_0_32px_rgba(0,135,90,.22),0_0_0_1px_rgba(255,255,255,.6)] bg-white/40 backdrop-blur-md dark:shadow-[0_0_32px_rgba(16,185,129,.22),0_0_0_1px_rgba(255,255,255,.15)] dark:bg-white/[.06]">
                <Mascot size={96} />
              </span>
              <h2 className="m-0 mt-5 text-center text-[30px] font-extrabold tracking-[-0.02em] text-ink">
                {greeting()}
                {firstName ? `, ${firstName}` : ''}
              </h2>
              <p className="m-0 mt-2 text-center text-[15px] text-ink-muted">
                <Trans>Hôm nay muốn xem gì ở</Trans> {currentFarm?.name ?? tr`trại`}?
              </p>
              <div className="mt-7 w-full">{composer}</div>
              {pending && !pending.conversationId && pending.error && (
                <p
                  role="alert"
                  className="m-0 mt-3 text-[13.5px] font-semibold text-[#d70015] dark:text-[#ff6961]"
                >
                  {pending.error}
                </p>
              )}
              <ul className="m-0 mt-5 grid w-full list-none grid-cols-1 gap-3 p-0 sm:grid-cols-3">
                {suggestions.map((s) => {
                  const Icon = s.icon;
                  return (
                    <li key={s.text}>
                      <button
                        type="button"
                        onClick={() => pick(s)}
                        className={`group flex h-full min-h-[118px] w-full cursor-pointer flex-col justify-between gap-3 p-3.5 text-left transition-all duration-200 ${glassCardClass} backdrop-blur-sm hover:-translate-y-0.5 hover:shadow-[inset_0_1px_0_rgba(255,255,255,.95),0_12px_28px_-10px_rgba(0,135,90,.24)] hover:ring-1 hover:ring-brand/50 dark:hover:shadow-[inset_0_1px_0_rgba(255,255,255,.12),0_12px_28px_-10px_rgba(0,0,0,.7)]`}
                      >
                        <span className="flex items-center justify-between">
                          <span
                            className="inline-flex h-8 w-8 items-center justify-center rounded-[9px] shadow-[0_1px_2px_rgba(0,0,0,.04)]"
                            style={{
                              color: s.tone,
                              background: `color-mix(in srgb, ${s.tone} 14%, var(--color-surface))`,
                            }}
                          >
                            <Icon className="h-4 w-4" aria-hidden />
                          </span>
                          <span className="text-[12.5px] font-semibold text-ink-muted">
                            {s.mode === 'ask' ? tr`Hỏi` : tr`Nhờ làm`}
                          </span>
                        </span>
                        <span className="text-[14px] font-semibold leading-5 text-ink">
                          {s.text}
                        </span>
                      </button>
                    </li>
                  );
                })}
              </ul>
            </div>
          </div>
        ) : (
          <>
            <div className="min-h-0 flex-1 overflow-y-auto">
              <div className="mx-auto flex w-full max-w-[760px] flex-col gap-6 px-4 py-6">
                {conversation.isLoading && (
                  <p className="m-0 text-center text-[13.5px] text-ink-muted">
                    <Trans>Đang tải hội thoại…</Trans>
                  </p>
                )}
                {conversation.isError && (
                  <p role="alert" className="m-0 text-center text-[13.5px] text-ink-muted">
                    <Trans>Không mở được hội thoại này.</Trans>
                  </p>
                )}
                {messages.map((m, i) =>
                  m.role === 'USER' ? (
                    <UserBubble key={m.id} text={forReader(m.content, names.people)} />
                  ) : (
                    <AssistantMessage
                      key={m.id}
                      message={m}
                      proposal={paired.get(m.id) ?? null}
                      names={names}
                      onAnswer={i === messages.length - 1 ? answer : undefined}
                      onAbilities={() => setPanelTab('abilities')}
                    />
                  ),
                )}
                {pendingHere && (
                  <>
                    <UserBubble
                      text={forReader(pendingHere.content, names.people)}
                      faded={!pendingHere.error}
                    />
                    {pendingHere.error ? (
                      <AssistantTurn label={tr`Chưa gửi được`} icon={TriangleAlert}>
                        <p className="m-0 max-w-[620px] rounded-[18px] rounded-tl-[6px] bg-surface px-4 py-3 text-[15px] leading-6 text-ink shadow-[0_0_0_1px_var(--color-line)]">
                          {pendingHere.error}
                        </p>
                        <span className="flex gap-2">
                          <button
                            type="button"
                            onClick={() => void run(pendingHere)}
                            className="inline-flex h-9 cursor-pointer items-center gap-1.5 rounded-[10px] border-0 bg-brand px-3.5 text-[14px] font-bold text-white hover:bg-brand-hover"
                          >
                            <RotateCcw className="h-4 w-4" aria-hidden />

                            <Trans>Thử lại</Trans>
                          </button>
                          <button
                            type="button"
                            onClick={() => {
                              setText(forReader(pendingHere.content, names.people));
                              setMode(pendingHere.mode);
                              setPending(null);
                              setFocusKey((k) => k + 1);
                            }}
                            className="h-9 cursor-pointer rounded-[10px] border-0 bg-transparent px-3 text-[14px] font-semibold text-ink-muted hover:bg-surface-sunken hover:text-ink"
                          >
                            <Trans>Sửa câu</Trans>
                          </button>
                        </span>
                      </AssistantTurn>
                    ) : (
                      <AssistantTurn
                        label={
                          pendingHere.mode === 'ask'
                            ? tr`Đang xem dữ liệu trại`
                            : tr`Đang soạn đề xuất`
                        }
                        icon={Loader2}
                      >
                        <span
                          className="inline-flex h-11 w-[72px] items-center justify-center gap-1.5 rounded-[18px] rounded-tl-[6px] bg-surface shadow-[0_0_0_1px_var(--color-line)]"
                          aria-label={tr`Đang trả lời`}
                        >
                          {[0, 1, 2].map((d) => (
                            <span
                              key={d}
                              className="h-1.5 w-1.5 animate-bounce rounded-full bg-ink-muted"
                              style={{ animationDelay: `${d * 140}ms` }}
                            />
                          ))}
                        </span>
                      </AssistantTurn>
                    )}
                  </>
                )}
                <div ref={end} />
              </div>
            </div>
            <div className="shrink-0 px-4 pb-4 pt-2">
              <div className="mx-auto w-full max-w-[760px]">{composer}</div>
            </div>
          </>
        )}
      </div>

      <div className="hidden min-h-0 xl:flex xl:flex-col">
        <AssistantPanel
          conversations={list.map((c) => ({
            ...c,
            title: c.title ? forReader(c.title, names.people) : c.title,
          }))}
          proposals={allProposals}
          names={names}
          owner={owner}
          tab={panelTab}
          onTab={setPanelTab}
          onOpen={(id) => open(id)}
        />
      </div>
    </section>
  );
};

export default AssistantPage;
