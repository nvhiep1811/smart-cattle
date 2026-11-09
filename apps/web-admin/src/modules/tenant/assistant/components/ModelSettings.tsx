import { useLingui, Trans } from '@lingui/react/macro';
import { t } from '@lingui/core/macro';
import React, { useState } from 'react';
import { Building2, Check, KeyRound, Layers, Loader2, Server } from 'lucide-react';
import { ApiError } from '@/api/http';
import type { AiMode, AiProvider, AiSettings } from '@/api/tenant/agent';
import { useConfirm } from '@/components/ui/useConfirm';
import { useAiSettings, useChangeAi } from '@/hooks/queries/tenant/useAgent';
import { MODE_LABEL } from '../agentLabels';

const MODES: { mode: AiMode; icon: typeof Server; sub: string }[] = [
  {
    mode: 'PLATFORM',
    icon: Server,
    get sub() {
      return t`Tính vào lượt AI của gói`;
    },
  },
  {
    mode: 'BYOK',
    icon: Building2,
    get sub() {
      return t`Chỉ dùng khoá trại đã lưu`;
    },
  },
  {
    mode: 'HYBRID',
    icon: Layers,
    get sub() {
      return t`Khoá trại trước, lỗi tạm thời dùng SmartCattle`;
    },
  },
];

const PROVIDERS: { id: AiProvider; name: string; mark: string; tone: string }[] = [
  { id: 'OPENAI', name: 'OpenAI', mark: 'O', tone: '#111827' },
  { id: 'ANTHROPIC', name: 'Anthropic', mark: 'A', tone: '#c2410c' },
  { id: 'GEMINI', name: 'Google Gemini', mark: 'G', tone: '#2563eb' },
  { id: 'DEEPSEEK', name: 'DeepSeek', mark: 'D', tone: '#4f46e5' },
];

const failText = (e: unknown) => {
  if (e instanceof ApiError) {
    if (e.status === 400) return t`Máy chủ chỉ nhận thay đổi này qua kết nối HTTPS.`;
    if (e.status === 403) return t`Chỉ chủ trại đổi được.`;
    if (e.status === 409) return t`Cài đặt vừa được đổi ở nơi khác. Xem lại rồi làm lại.`;
    if (e.status === 429) return t`Thao tác hơi nhanh, đợi một chút.`;
    if (e.status === 503) return t`Tính năng này đang tắt trên máy chủ.`;
  }
  return t`Chưa lưu được. Thử lại sau.`;
};

const day = (at: string) => new Date(at).toLocaleDateString('vi-VN');

/**
 * "Mô hình AI" (Owner): who answers — SmartCattle's AI, the farm's own provider key, or both — and the farm's keys.
 * The server picks the exact model; a key is sent once, never shown again or kept in the page.
 */
export const ModelSettings: React.FC = () => {
  const { t } = useLingui();
  const settings = useAiSettings(true);
  const change = useChangeAi();
  const [confirmDialog, ask] = useConfirm();
  const [choice, setChoice] = useState<AiMode | null>(null);
  const [consent, setConsent] = useState(false);
  const [editing, setEditing] = useState<AiProvider | null>(null);
  const [key, setKey] = useState('');
  const [error, setError] = useState<string | null>(null);

  if (settings.isLoading)
    return (
      <p className="m-0 px-1 text-[13.5px] text-ink-muted">
        <Trans>Đang tải…</Trans>
      </p>
    );
  if (!settings.data)
    return (
      <p className="m-0 px-1 text-[13.5px] text-ink-muted">
        <Trans>Chưa đọc được cài đặt AI.</Trans>
      </p>
    );
  const s: AiSettings = settings.data;
  const keys = new Map(s.credentials.map((c) => [c.provider, c] as const));
  const hasKey = s.credentials.some((c) => c.status === 'CONFIGURED');
  const picked = choice ?? s.mode;
  const dirty = picked !== s.mode;

  const run = async (job: () => Promise<unknown>) => {
    setError(null);
    try {
      await job();
      return true;
    } catch (e) {
      setError(failText(e));
      return false;
    }
  };

  const apply = () =>
    run(() =>
      change.mode.mutateAsync({
        mode: picked,
        expectedRevision: s.revision,
        ...(picked === 'HYBRID' ? { platformFallbackConsent: true } : {}),
      }),
    ).then((ok) => ok && setChoice(null));

  const saveKey = (provider: AiProvider) =>
    run(() =>
      change.saveKey.mutateAsync({
        provider,
        key: key.trim(),
        revision: keys.get(provider)?.revision ?? 0,
      }),
    ).then((ok) => {
      // The key leaves the page either way: it is never kept after the attempt.
      setKey('');
      if (ok) setEditing(null);
    });

  const revoke = async (provider: AiProvider, name: string) => {
    const credential = keys.get(provider);
    if (!credential) return;
    const ok = await ask({
      title: t`Gỡ khoá ${name}?`,
      body:
        s.mode === 'PLATFORM'
          ? t`Trại đang dùng AI SmartCattle nên trợ lý vẫn chạy bình thường.`
          : t`Trại đang dùng khoá riêng: gỡ xong, trợ lý sẽ lỗi cho tới khi bạn đổi chế độ hoặc thêm khoá khác.`,
      confirm: t`Gỡ khoá`,
      danger: true,
    });
    if (ok)
      await run(() => change.revokeKey.mutateAsync({ provider, revision: credential.revision }));
  };

  const busy = change.mode.isPending || change.saveKey.isPending || change.revokeKey.isPending;

  return (
    <div className="flex flex-col gap-5">
      <section>
        <h3 className="m-0 mb-2 px-1 text-[15px] font-bold text-ink">
          <Trans>Ai trả lời</Trans>
        </h3>
        <div role="radiogroup" aria-label={t`Ai trả lời`} className="flex flex-col gap-1.5">
          {MODES.map(({ mode, icon: Icon, sub }) => {
            const on = picked === mode;
            const needsKey = mode !== 'PLATFORM' && !hasKey;
            return (
              <button
                key={mode}
                type="button"
                role="radio"
                aria-checked={on}
                disabled={needsKey}
                title={needsKey ? t`Thêm một khoá AI của trại trước` : undefined}
                onClick={() => {
                  setChoice(mode);
                  setConsent(false);
                  setError(null);
                }}
                className={`flex w-full cursor-pointer items-center gap-3 rounded-xl border-0 p-2.5 text-left disabled:cursor-not-allowed disabled:opacity-45 ${
                  on
                    ? 'bg-[color-mix(in_srgb,var(--color-brand)_11%,var(--color-surface))] shadow-[0_0_0_1.5px_var(--color-brand)]'
                    : 'bg-surface-sunken hover:bg-[color-mix(in_srgb,var(--color-ink)_7%,var(--color-surface-sunken))]'
                }`}
              >
                <span
                  className={`inline-flex h-9 w-9 shrink-0 items-center justify-center rounded-[10px] ${on ? 'bg-brand text-white' : 'bg-surface text-ink-muted'}`}
                >
                  <Icon className="h-4 w-4" aria-hidden />
                </span>
                <span className="flex min-w-0 flex-1 flex-col">
                  <strong className="text-[14px] text-ink">{MODE_LABEL[mode]}</strong>
                  <span className="text-[12.5px] leading-4 text-ink-muted">{sub}</span>
                </span>
                {s.mode === mode && (
                  <Check className="h-4 w-4 shrink-0 text-brand-ink" aria-label={t`Đang dùng`} />
                )}
              </button>
            );
          })}
        </div>
        {dirty && (
          <div className="mt-2 flex flex-col gap-2 px-1">
            {picked === 'HYBRID' && (
              <label className="flex cursor-pointer items-start gap-2 text-[13px] leading-5 text-ink">
                <input
                  type="checkbox"
                  checked={consent}
                  onChange={(e) => setConsent(e.target.checked)}
                  className="mt-0.5 h-4 w-4 accent-[var(--color-brand)]"
                />

                <Trans>Đồng ý dùng AI SmartCattle (tính lượt gói) khi khoá trại lỗi tạm thời</Trans>
              </label>
            )}
            <span className="flex gap-2">
              <button
                type="button"
                disabled={busy || (picked === 'HYBRID' && !consent)}
                onClick={() => void apply()}
                className="inline-flex h-9 cursor-pointer items-center gap-1.5 rounded-[10px] border-0 bg-brand px-3.5 text-[14px] font-bold text-white hover:bg-brand-hover disabled:cursor-default disabled:opacity-50"
              >
                {change.mode.isPending && <Loader2 className="h-4 w-4 animate-spin" aria-hidden />}
                <Trans>Dùng</Trans> {MODE_LABEL[picked]}
              </button>
              <button
                type="button"
                onClick={() => setChoice(null)}
                className="h-9 cursor-pointer rounded-[10px] border-0 bg-transparent px-3 text-[14px] font-semibold text-ink-muted hover:bg-surface-sunken hover:text-ink"
              >
                <Trans>Huỷ</Trans>
              </button>
            </span>
          </div>
        )}
      </section>

      <section>
        <h3 className="m-0 mb-1 px-1 text-[15px] font-bold text-ink">
          <Trans>Khoá AI của trại</Trans>
        </h3>
        <ul className="m-0 list-none p-0">
          {PROVIDERS.map((p) => {
            const c = keys.get(p.id);
            const stored = c?.status === 'CONFIGURED';
            const open = editing === p.id;
            return (
              <li key={p.id} className="border-b border-line px-1 py-2.5 last:border-b-0">
                <span className="flex items-center gap-3">
                  <span
                    aria-hidden
                    className="inline-flex h-8 w-8 shrink-0 items-center justify-center rounded-[9px] text-[13px] font-extrabold"
                    style={{
                      color: p.tone,
                      background: `color-mix(in srgb, ${p.tone} 12%, var(--color-surface))`,
                    }}
                  >
                    {p.mark}
                  </span>
                  <span className="flex min-w-0 flex-1 flex-col">
                    <strong className="truncate text-[14px] text-ink">{p.name}</strong>
                    <span
                      className={`text-[12.5px] ${stored ? 'text-brand-ink' : 'text-ink-muted'}`}
                    >
                      {stored ? t`Đã lưu · ${day(c.updatedAt)}` : c ? t`Đã gỡ` : t`Chưa có khoá`}
                    </span>
                  </span>
                  {!open && (
                    <button
                      type="button"
                      disabled={busy}
                      onClick={() => {
                        setEditing(p.id);
                        setKey('');
                        setError(null);
                      }}
                      className="h-8 cursor-pointer rounded-[9px] border-0 bg-surface-sunken px-2.5 text-[13px] font-semibold text-ink hover:bg-[color-mix(in_srgb,var(--color-ink)_8%,var(--color-surface-sunken))]"
                    >
                      {stored ? 'Thay' : t`Thêm`}
                    </button>
                  )}
                  {!open && stored && (
                    <button
                      type="button"
                      disabled={busy}
                      onClick={() => void revoke(p.id, p.name)}
                      className="h-8 cursor-pointer rounded-[9px] border-0 bg-transparent px-2 text-[13px] font-semibold text-danger hover:bg-surface-sunken"
                    >
                      <Trans>Gỡ</Trans>
                    </button>
                  )}
                </span>
                {open && (
                  <form
                    className="mt-2 flex items-center gap-2"
                    onSubmit={(e) => {
                      e.preventDefault();
                      if (key.trim()) void saveKey(p.id);
                    }}
                  >
                    <label className="flex h-9 min-w-0 flex-1 items-center gap-2 rounded-[9px] bg-surface-sunken px-2.5 focus-within:shadow-[0_0_0_1.5px_var(--color-brand)]">
                      <KeyRound className="h-4 w-4 shrink-0 text-ink-muted" aria-hidden />
                      <input
                        type="password"
                        autoComplete="off"
                        spellCheck={false}
                        autoFocus
                        value={key}
                        maxLength={4096}
                        onChange={(e) => setKey(e.target.value)}
                        aria-label={t`Khoá ${p.name}`}
                        placeholder={t`Dán khoá API`}
                        className="min-w-0 flex-1 border-0 bg-transparent text-[13.5px] text-ink outline-none placeholder:text-ink-muted"
                      />
                    </label>
                    <button
                      type="submit"
                      disabled={!key.trim() || busy}
                      className="inline-flex h-9 cursor-pointer items-center rounded-[9px] border-0 bg-brand px-3 text-[13px] font-bold text-white hover:bg-brand-hover disabled:cursor-default disabled:opacity-50"
                    >
                      {change.saveKey.isPending ? (
                        <Loader2 className="h-4 w-4 animate-spin" aria-hidden />
                      ) : (
                        t`Lưu`
                      )}
                    </button>
                    <button
                      type="button"
                      onClick={() => {
                        setEditing(null);
                        setKey('');
                      }}
                      className="h-9 cursor-pointer rounded-[9px] border-0 bg-transparent px-2 text-[13px] font-semibold text-ink-muted hover:text-ink"
                    >
                      <Trans>Huỷ</Trans>
                    </button>
                  </form>
                )}
              </li>
            );
          })}
        </ul>
      </section>

      {error && (
        <p
          role="alert"
          className="m-0 px-1 text-[13px] font-semibold text-[#d70015] dark:text-[#ff6961]"
        >
          {error}
        </p>
      )}
      <p className="m-0 px-1 text-[12.5px] leading-5 text-ink-muted">
        <Trans>
          Khoá chỉ gửi một lần và không hiện lại. Lưu khoá chưa phải là đã kiểm tra với nhà cung
          cấp; mô hình cụ thể do máy chủ chọn.
        </Trans>
      </p>
      {confirmDialog}
    </div>
  );
};
