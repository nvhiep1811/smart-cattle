import { useLingui, Trans } from '@lingui/react/macro';
import { t as tr } from '@lingui/core/macro';
import React, { useState } from 'react';
import { Dialog } from '@/components/ui/Dialog';
import { closeDialog } from '@/components/ui/dialogActions';
import { Button } from '@/components/ui/Button';
import { FieldLabel, Input } from '@/components/ui/Input';
import { Activity, Scale } from 'lucide-react';
import { ApiError } from '@/api/http';
import { newIdempotencyKey } from '@/api/http';
import { useRecordHealth, useRecordWeight } from '@/hooks/queries/tenant/useCattleTwin';

/** "2026-10-04T07:30" for a datetime-local input, in the browser's (the farm's) time. */
const nowLocal = () => {
  const d = new Date();
  const p = (n: number) => String(n).padStart(2, '0');
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}T${p(d.getHours())}:${p(d.getMinutes())}`;
};

const failure = (err: unknown) =>
  err instanceof ApiError && err.status === 403
    ? tr`Bạn không có quyền ghi cho con bò này.`
    : err instanceof ApiError && err.status === 409
      ? tr`Con bò không còn trong trại.`
      : err instanceof ApiError && err.status === 400
        ? tr`Thông tin chưa hợp lệ.`
        : tr`Không lưu được. Thử lại sau.`;

export const WeightDialog: React.FC<{ cattleId: string; code: string; onClose: () => void }> = ({
  cattleId,
  code,
  onClose,
}) => {
  const { t: tr } = useLingui();
  const save = useRecordWeight(cattleId);
  const [key] = useState(newIdempotencyKey);
  const [at, setAt] = useState(nowLocal);
  const [kg, setKg] = useState('');
  const [error, setError] = useState<string | null>(null);
  const value = Number(kg.replace(',', '.'));
  const valid = kg.trim() !== '' && value > 0 && value < 2000 && at !== '' && at <= nowLocal();

  const submit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!valid) return;
    try {
      await save.mutateAsync({ measuredAt: `${at}:00`, weightKg: value, key });
      (e.target as HTMLElement).closest('dialog')?.close();
    } catch (err) {
      setError(failure(err));
    }
  };

  return (
    <Dialog
      title={tr`Ghi cân nặng · ${code}`}
      onClose={onClose}
      width="440px"
      as="form"
      onSubmit={(e) => void submit(e)}
      footer={
        <>
          {error && (
            <p role="alert" className="m-0 text-sm font-semibold text-danger">
              {error}
            </p>
          )}
          <span className="flex-1" />
          <Button type="button" onClick={closeDialog} variant="secondary" size="compact">
            <Trans>Huỷ</Trans>
          </Button>
          <Button type="submit" disabled={!valid || save.isPending} variant="brand" size="compact">
            <Scale className="h-[18px] w-[18px]" aria-hidden />

            <Trans>Lưu</Trans>
          </Button>
        </>
      }
    >
      <div className="flex flex-col gap-4">
        <label className="flex flex-col gap-2">
          <FieldLabel as="span">
            <Trans>Cân nặng (kg)</Trans>
          </FieldLabel>
          <Input
            inputMode="decimal"
            autoFocus
            value={kg}
            onChange={(e) => setKg(e.target.value)}
            placeholder="452"
            className="font-mono text-xl"
          />
        </label>
        <label className="flex flex-col gap-2">
          <FieldLabel as="span">
            <Trans>Lúc cân</Trans>
          </FieldLabel>
          <Input
            type="datetime-local"
            value={at}
            max={nowLocal()}
            onChange={(e) => setAt(e.target.value)}
          />
        </label>
      </div>
    </Dialog>
  );
};

const SEVERITIES = [
  {
    key: 'MILD',
    get label() {
      return tr`Nhẹ`;
    },
  },
  {
    key: 'MODERATE',
    get label() {
      return tr`Vừa`;
    },
  },
  {
    key: 'SEVERE',
    get label() {
      return tr`Nặng`;
    },
  },
] as const;

export const HealthDialog: React.FC<{ cattleId: string; code: string; onClose: () => void }> = ({
  cattleId,
  code,
  onClose,
}) => {
  const { t: tr } = useLingui();
  const save = useRecordHealth(cattleId);
  const [key] = useState(newIdempotencyKey);
  const [at, setAt] = useState(nowLocal);
  const [symptoms, setSymptoms] = useState('');
  const [severity, setSeverity] = useState<(typeof SEVERITIES)[number]['key']>('MILD');
  const [temp, setTemp] = useState('');
  const [followUp, setFollowUp] = useState('');
  const [error, setError] = useState<string | null>(null);
  const t = temp.trim() === '' ? undefined : Number(temp.replace(',', '.'));
  const valid =
    symptoms.trim() !== '' &&
    at !== '' &&
    at <= nowLocal() &&
    (t === undefined || (t >= 30 && t <= 45));

  const submit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!valid) return;
    try {
      await save.mutateAsync({
        key,
        body: {
          observedAt: `${at}:00`,
          symptoms: symptoms.trim(),
          severity,
          temperature: t,
          followUp: followUp.trim() || undefined,
        },
      });
      (e.target as HTMLElement).closest('dialog')?.close();
    } catch (err) {
      setError(failure(err));
    }
  };

  return (
    <Dialog
      title={tr`Ghi sức khoẻ · ${code}`}
      onClose={onClose}
      width="520px"
      as="form"
      onSubmit={(e) => void submit(e)}
      footer={
        <>
          {error && (
            <p role="alert" className="m-0 text-sm font-semibold text-danger">
              {error}
            </p>
          )}
          <span className="flex-1" />
          <Button type="button" onClick={closeDialog} variant="secondary" size="compact">
            <Trans>Huỷ</Trans>
          </Button>
          <Button type="submit" disabled={!valid || save.isPending} variant="brand" size="compact">
            <Activity className="h-[18px] w-[18px]" aria-hidden />

            <Trans>Lưu</Trans>
          </Button>
        </>
      }
    >
      <div className="flex flex-col gap-4">
        <label className="flex flex-col gap-2">
          <FieldLabel as="span">
            <Trans>Triệu chứng</Trans>
          </FieldLabel>
          <Input
            autoFocus
            value={symptoms}
            maxLength={1000}
            onChange={(e) => setSymptoms(e.target.value)}
            placeholder={tr`Ho khan, chảy nước mũi`}
          />
        </label>
        <div className="flex flex-col gap-2">
          <FieldLabel as="span" id="sev-label">
            <Trans>Mức độ</Trans>
          </FieldLabel>
          <div
            role="radiogroup"
            aria-labelledby="sev-label"
            className="flex h-11 gap-1 rounded-xl bg-surface-sunken p-1"
          >
            {SEVERITIES.map((s) => (
              <button
                key={s.key}
                type="button"
                role="radio"
                aria-checked={severity === s.key}
                onClick={() => setSeverity(s.key)}
                className={`flex-1 cursor-pointer rounded-[10px] text-sm font-bold focus-visible:outline-2 focus-visible:outline-focus ${
                  severity === s.key
                    ? 'bg-surface text-ink shadow-sm'
                    : 'text-ink-muted hover:text-ink'
                }`}
              >
                {s.label}
              </button>
            ))}
          </div>
        </div>
        <div className="grid grid-cols-2 gap-3">
          <label className="flex flex-col gap-2">
            <FieldLabel as="span">
              <Trans>Nhiệt độ (°C)</Trans>
            </FieldLabel>
            <Input
              inputMode="decimal"
              value={temp}
              onChange={(e) => setTemp(e.target.value)}
              placeholder="38,6"
              className="font-mono"
            />
          </label>
          <label className="flex flex-col gap-2">
            <FieldLabel as="span">
              <Trans>Lúc ghi</Trans>
            </FieldLabel>
            <Input
              type="datetime-local"
              value={at}
              max={nowLocal()}
              onChange={(e) => setAt(e.target.value)}
            />
          </label>
        </div>
        <label className="flex flex-col gap-2">
          <FieldLabel as="span">
            <Trans>Theo dõi</Trans>
          </FieldLabel>
          <Input
            value={followUp}
            maxLength={1000}
            onChange={(e) => setFollowUp(e.target.value)}
            placeholder={tr`Đo nhiệt 2 lần/ngày trong 3 ngày`}
          />
        </label>
      </div>
    </Dialog>
  );
};
