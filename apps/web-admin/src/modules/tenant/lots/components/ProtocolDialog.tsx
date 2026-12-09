import { useLingui, Trans } from '@lingui/react/macro';
import React from 'react';
import { Check, Minus, Plus, ShieldAlert, Stethoscope } from 'lucide-react';
import type { CareProtocol } from '@/api/tenant/careTemplates';
import { Button } from '@/components/ui/Button';
import { glassControlClass } from '@/components/ui/classes';
import { Dialog } from '@/components/ui/Dialog';
import { closeDialog } from '@/components/ui/dialogActions';
import { IosSection } from '@/components/ui/IosPanel';
import { useHealthSigns } from '@/hooks/queries/tenant/useHealthCases';
import { useDialogDraft } from '@/hooks/useDialogDraft';

const stepClass =
  'inline-flex h-8 w-8 shrink-0 cursor-pointer items-center justify-center rounded-lg border-0 bg-surface-sunken text-ink hover:bg-line disabled:cursor-not-allowed disabled:opacity-40';

const fieldClass =
  'h-10 min-w-0 rounded-[10px] border-0 bg-surface-sunken px-3 text-[15px] text-ink outline-none placeholder:text-ink-placeholder focus-visible:outline-2 focus-visible:outline-focus';

/** The protocol in the toolbar: its disease (and a shield when it spreads); opens the protocol's facts. */
export const ProtocolButton: React.FC<{ protocol: CareProtocol; onClick: () => void }> = ({
  protocol,
  onClick,
}) => {
  const { t } = useLingui();
  return (
    <button
      type="button"
      onClick={onClick}
      aria-label={t`Thông tin phác đồ`}
      className={`${glassControlClass} max-w-[260px] cursor-pointer border-0 font-bold hover:bg-white/80 focus-visible:outline-2 focus-visible:outline-focus dark:hover:bg-white/10`}
    >
      <Stethoscope className="h-4 w-4 shrink-0 text-brand-ink" aria-hidden />
      <span className={`truncate ${protocol.disease ? 'text-ink' : 'text-ink-placeholder'}`}>
        {protocol.disease || t`Bệnh?`}
      </span>
      {protocol.contagious && (
        <ShieldAlert className="h-4 w-4 shrink-0 text-danger" aria-label={t`Bệnh lây`} />
      )}
      {(protocol.signs?.length ?? 0) > 0 && (
        <span className="text-[13px] font-semibold text-ink-muted tabular-nums">
          · {protocol.signs?.length}
        </span>
      )}
    </button>
  );
};

/**
 * What a treatment protocol treats and how its case is judged (design: luồng làm việc, mục 10, lớp 2): the disease,
 * whether it spreads (the cow is isolated), the day the case goes to Chờ đánh giá, the report signs it fits (the
 * health book suggests the protocol for them) and what to do when the cow does not improve.
 */
export const ProtocolDialog: React.FC<{
  name: string;
  protocol: CareProtocol;
  lengthDays: number;
  editable: boolean;
  onSave: (next: CareProtocol) => void;
  onClose: () => void;
}> = ({ name, protocol, lengthDays, editable, onSave, onClose }) => {
  const draft = useDialogDraft(`protocol:${name}`);
  const { t } = useLingui();
  const signs = useHealthSigns().data ?? [];
  const [p, setP] = draft.useField('p', protocol);
  const set = (patch: Partial<CareProtocol>) => setP((now) => ({ ...now, ...patch }));
  const picked = p.signs ?? [];
  const assess = Math.min(p.assessDay ?? lengthDays, lengthDays);
  const day = (n: number) => set({ assessDay: Math.max(1, Math.min(lengthDays, n || 1)) });

  return (
    <Dialog
      title={t`Thông tin phác đồ`}
      description={name}
      onClose={onClose}
      width="600px"
      as="form"
      onSubmit={(e) => {
        e.preventDefault();
        draft.clear();
        onSave({ ...p, disease: p.disease.trim(), escalation: p.escalation?.trim() || null });
      }}
      bodyClassName="flex flex-col gap-5 bg-[color-mix(in_srgb,var(--color-surface-sunken)_55%,var(--color-surface))]"
      footer={
        <div className="flex w-full items-center justify-end gap-3">
          <Button variant="secondary" size="compact" onClick={closeDialog}>
            {editable ? t`Huỷ` : t`Đóng`}
          </Button>
          {editable && (
            <Button type="submit" variant="brand" size="compact" disabled={!p.disease.trim()}>
              Xong
            </Button>
          )}
        </div>
      }
    >
      <fieldset disabled={!editable} className="m-0 flex min-w-0 flex-col gap-5 border-0 p-0">
        <IosSection title={t`Bệnh`}>
          <div className="flex items-center gap-3 px-4 py-3">
            <input
              value={p.disease}
              maxLength={120}
              required
              placeholder={t`Nhập tên bệnh`}
              onChange={(e) => set({ disease: e.target.value })}
              aria-label={t`Bệnh`}
              className={`${fieldClass} flex-1 font-bold`}
            />
          </div>
          <label className="flex min-h-[52px] cursor-pointer items-center justify-between gap-3 px-4">
            <span className="flex items-center gap-2.5 text-[15px] font-semibold text-ink">
              <ShieldAlert
                className={`h-[18px] w-[18px] ${p.contagious ? 'text-danger' : 'text-ink-muted'}`}
                aria-hidden
              />

              <Trans>Bệnh lây · cách ly</Trans>
            </span>
            <input
              type="checkbox"
              role="switch"
              checked={p.contagious}
              onChange={(e) => set({ contagious: e.target.checked })}
              className="peer sr-only"
            />
            <span
              aria-hidden
              className="relative h-[30px] w-[50px] shrink-0 rounded-full bg-line transition-colors after:absolute after:left-[2px] after:top-[2px] after:h-[26px] after:w-[26px] after:rounded-full after:bg-white after:shadow-[0_2px_6px_rgba(0,0,0,.18)] after:transition-transform after:content-[''] peer-checked:bg-danger peer-checked:after:translate-x-5 peer-focus-visible:outline-2 peer-focus-visible:outline-focus"
            />
          </label>
          <div className="flex min-h-[52px] items-center justify-between gap-3 px-4">
            <span className="text-[15px] font-semibold text-ink">
              <Trans>Đánh giá ngày</Trans>
            </span>
            <span className="flex items-center gap-2 tabular-nums">
              <button
                type="button"
                onClick={() => day(assess - 1)}
                disabled={assess <= 1}
                aria-label={t`Đánh giá sớm một ngày`}
                className={stepClass}
              >
                <Minus className="h-4 w-4" aria-hidden />
              </button>
              <input
                type="number"
                min={1}
                max={lengthDays}
                value={assess}
                onChange={(e) => day(Number(e.target.value))}
                aria-label={t`Đánh giá ngày`}
                className="h-8 w-10 rounded-lg border-0 bg-transparent text-center text-[17px] font-extrabold text-ink outline-none [appearance:textfield] focus-visible:bg-surface-sunken [&::-webkit-inner-spin-button]:appearance-none"
              />
              <button
                type="button"
                onClick={() => day(assess + 1)}
                disabled={assess >= lengthDays}
                aria-label={t`Đánh giá muộn một ngày`}
                className={stepClass}
              >
                <Plus className="h-4 w-4" aria-hidden />
              </button>
              <span className="w-10 text-[14px] text-ink-muted">/ {lengthDays}</span>
            </span>
          </div>
        </IosSection>

        <IosSection
          title={t`Hợp với triệu chứng`}
          aside={<span className="tabular-nums">{picked.length}</span>}
        >
          <div role="group" aria-label={t`Hợp với triệu chứng`} className="grid grid-cols-2">
            {signs.map((s, i) => {
              const on = picked.includes(s.code);
              return (
                <button
                  key={s.code}
                  type="button"
                  aria-pressed={on}
                  onClick={() =>
                    set({ signs: on ? picked.filter((c) => c !== s.code) : [...picked, s.code] })
                  }
                  className={`flex min-h-11 cursor-pointer items-center gap-2.5 border-0 border-line bg-transparent px-4 text-left text-[14.5px] text-ink hover:bg-surface-sunken disabled:cursor-default disabled:hover:bg-transparent ${
                    i % 2 === 0 ? 'border-r' : ''
                  } ${i < signs.length - (signs.length % 2 || 2) ? 'border-b' : ''}`}
                >
                  <span
                    aria-hidden
                    className={`inline-flex h-[22px] w-[22px] shrink-0 items-center justify-center rounded-full ${
                      on ? 'bg-brand text-on-brand' : 'ring-[1.5px] ring-inset ring-line'
                    }`}
                  >
                    {on && <Check className="h-3.5 w-3.5" strokeWidth={3} />}
                  </span>
                  <span className="min-w-0 flex-1 truncate">{s.label}</span>
                  {s.contagious && (
                    <span
                      className="h-2 w-2 shrink-0 rounded-full bg-danger"
                      aria-label={t`dấu hiệu lây`}
                    />
                  )}
                </button>
              );
            })}
          </div>
        </IosSection>

        <IosSection title={t`Khi không đỡ`}>
          <div className="px-4 py-3">
            <textarea
              value={p.escalation ?? ''}
              maxLength={500}
              rows={2}
              placeholder={t`Nhập hướng xử lý`}
              onChange={(e) => set({ escalation: e.target.value })}
              aria-label={t`Khi không đỡ`}
              className={`${fieldClass} h-auto w-full resize-none py-2.5 leading-snug`}
            />
          </div>
        </IosSection>
      </fieldset>
    </Dialog>
  );
};
