import { useLingui, Trans } from '@lingui/react/macro';
import { t } from '@lingui/core/macro';
import React, { useImperativeHandle, useRef, useState } from 'react';
import { QRCodeSVG } from 'qrcode.react';
import { Check, ChevronRight, Clock, Copy, KeyRound, ScanQrCode, Smartphone } from 'lucide-react';
import type { ActivationCode, Worker } from '@/api/tenant/workers';
import { Avatar } from './StaffBits';
import { formatPhone, nameOf } from '../staffLabels';

const STEPS = [
  {
    icon: Smartphone,
    get label() {
      return t`Mở app SmartCattle`;
    },
  },
  {
    icon: ScanQrCode,
    get label() {
      return t`Quét mã`;
    },
  },
  {
    icon: KeyRound,
    get label() {
      return t`Đặt mật khẩu`;
    },
  },
];

const hoursLeft = (expiresAt: string) =>
  Math.max(0, Math.round((Date.parse(expiresAt) - Date.now()) / 3_600_000));

const escapeHtml = (text: string) =>
  text.replace(/[&<>"]/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' })[c]!);

/** A one-page sheet the owner can hand to the worker: QR, code, name and the three steps. */
const printSheet = (worker: Worker, code: ActivationCode, qr: SVGSVGElement | null) => {
  const win = window.open('', '_blank', 'width=640,height=820');
  if (!win || !qr) return;
  const name = escapeHtml(nameOf(worker));
  const until = escapeHtml(new Date(code.expiresAt).toLocaleString(document.documentElement.lang));
  const title = t`Phiếu kích hoạt · ${name}`;
  const validUntil = t`Dùng được đến ${until}`;
  const steps = [t`Mở app SmartCattle`, t`Quét mã hoặc nhập mã`, t`Đặt mật khẩu`];
  win.document
    .write(`<!doctype html><html lang="${document.documentElement.lang}"><head><meta charset="utf-8"><title>${title}</title>
<style>body{font-family:system-ui,sans-serif;margin:48px;color:#111827;text-align:center}
h1{font-size:28px;margin:0 0 4px}p{margin:4px 0;color:#4b5563}.code{font:700 44px/1.2 ui-monospace,monospace;letter-spacing:.08em;margin:24px 0 8px}
svg{width:280px;height:280px;margin:24px auto 0;display:block}ol{text-align:left;display:inline-block;font-size:18px;line-height:1.8}</style></head>
<body><h1>${name}</h1><p>${escapeHtml(worker.employeeCode ?? '')} · ${escapeHtml(formatPhone(worker.phone))}</p>
${qr.outerHTML}<div class="code">${escapeHtml(code.code)}</div>
<p>${validUntil}</p>
<ol>${steps.map((step) => `<li>${step}</li>`).join('')}</ol></body></html>`);
  win.document.close();
  win.focus();
  win.print();
};

export type ActivationPanelHandle = { print: () => void };

/** The code / QR a worker activates with. Only shown right after it is issued; the server keeps its hash. */
export const ActivationPanel: React.FC<{
  worker: Worker;
  code: ActivationCode;
  ref?: React.Ref<ActivationPanelHandle>;
}> = ({ worker, code, ref }) => {
  const { t } = useLingui();
  const qr = useRef<SVGSVGElement>(null);
  useImperativeHandle(ref, () => ({ print: () => printSheet(worker, code, qr.current) }), [
    worker,
    code,
  ]);
  const [copied, setCopied] = useState(false);
  const hours = hoursLeft(code.expiresAt);

  const copy = async () => {
    try {
      await navigator.clipboard.writeText(code.code);
      setCopied(true);
      window.setTimeout(() => setCopied(false), 1600);
    } catch {
      setCopied(false);
    }
  };

  return (
    <div className="grid items-center gap-7 rounded-[20px] bg-surface-sunken p-6 md:grid-cols-[252px_minmax(0,1fr)]">
      <div className="relative mx-auto flex h-[252px] w-[252px] items-center justify-center rounded-[20px] border border-line bg-white shadow-[0_8px_24px_-12px_rgba(16,24,40,0.25)]">
        <QRCodeSVG
          ref={qr}
          value={code.link}
          size={204}
          level="M"
          marginSize={0}
          title={t`Mã QR kích hoạt cho ${{ workerName: nameOf(worker) }}`}
          imageSettings={{
            src:
              'data:image/svg+xml;utf8,' +
              encodeURIComponent(
                '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 40 40"><rect width="40" height="40" rx="9" fill="#047857"/><g transform="translate(8 8)" fill="none" stroke="#fff" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M2.6 17.4A2 2 0 0 0 2 18.8V21a1 1 0 0 0 1 1h3a1 1 0 0 0 1-1v-1a1 1 0 0 1 1-1h1a1 1 0 0 0 1-1v-1a1 1 0 0 1 1-1h.2a2 2 0 0 0 1.4-.6l.8-.8a6.5 6.5 0 1 0-4-4z"/><circle cx="16.5" cy="7.5" r=".5" fill="#fff"/></g></svg>',
              ),
            height: 40,
            width: 40,
            excavate: true,
          }}
        />
      </div>
      <div className="flex min-w-0 flex-col gap-4">
        <div className="flex items-center gap-3">
          <Avatar name={nameOf(worker)} size={40} />
          <span className="flex min-w-0 flex-col">
            <span className="truncate text-base font-bold text-ink">{nameOf(worker)}</span>
            <span className="truncate font-mono text-xs font-semibold text-ink-muted">
              {[worker.employeeCode, formatPhone(worker.phone)].filter(Boolean).join(' · ')}
            </span>
          </span>
        </div>
        <div className="flex items-center gap-3">
          <span
            className="font-mono text-[44px] font-bold leading-none tracking-[0.06em] text-ink tabular-nums"
            aria-label={t`Mã kích hoạt ${{ code: code.code.split('').join(' ') }}`}
          >
            {code.code}
          </span>
          <button
            type="button"
            onClick={() => void copy()}
            aria-label={copied ? t`Đã chép mã` : t`Chép mã`}
            className="inline-flex h-9 w-9 cursor-pointer items-center justify-center rounded-[10px] border border-line-strong bg-surface text-ink-muted hover:text-ink focus-visible:outline-2 focus-visible:outline-focus"
          >
            {copied ? (
              <Check className="h-4 w-4 text-brand-ink" aria-hidden />
            ) : (
              <Copy className="h-4 w-4" aria-hidden />
            )}
          </button>
        </div>
        <span className="inline-flex w-fit items-center gap-2 rounded-full bg-[color-mix(in_srgb,#d97706_12%,var(--color-surface))] px-3 py-1.5 text-sm font-bold text-[#b45309] dark:text-[#fbbf24]">
          <Clock className="h-4 w-4" aria-hidden />
          <Trans>Dùng được trong</Trans> {hours} <Trans>giờ</Trans>
        </span>
        <ol className="m-0 flex list-none items-start gap-2 p-0" aria-label={t`Các bước kích hoạt`}>
          {STEPS.map((step, i) => {
            const Icon = step.icon;
            return (
              <React.Fragment key={step.label}>
                {i > 0 && (
                  <li aria-hidden className="mt-4 shrink-0">
                    <ChevronRight className="h-4 w-4 text-ink-muted/60" />
                  </li>
                )}
                <li className="flex w-[118px] flex-col items-center gap-2 text-center">
                  <span className="relative flex h-12 w-12 items-center justify-center rounded-2xl bg-[color-mix(in_srgb,var(--color-brand)_12%,var(--color-surface))] text-brand-ink">
                    <Icon className="h-5 w-5" aria-hidden />
                    <span className="absolute -left-1.5 -top-1.5 flex h-5 w-5 items-center justify-center rounded-full bg-brand text-[11px] font-black text-on-brand">
                      {i + 1}
                    </span>
                  </span>
                  <span className="text-[13px] font-bold leading-4 text-ink">{step.label}</span>
                </li>
              </React.Fragment>
            );
          })}
        </ol>
      </div>
    </div>
  );
};
