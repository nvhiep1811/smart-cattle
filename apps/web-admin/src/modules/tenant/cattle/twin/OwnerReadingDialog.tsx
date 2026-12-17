import { useLingui } from '@lingui/react/macro';
import React, { useMemo, useRef, useState } from 'react';
import { ClipboardPlus, ShieldAlert } from 'lucide-react';
import { ApiError, newIdempotencyKey } from '@/api/http';
import {
  UNASSESSED,
  conditionHealthy,
  settle,
  type Condition,
} from '@/components/domain/condition';
import { ConditionPicker } from '@/components/domain/ConditionPicker';
import { Button } from '@/components/ui/Button';
import { Dialog } from '@/components/ui/Dialog';
import { FieldLabel, Input } from '@/components/ui/Input';
import { Select } from '@/components/ui/Select';
import { closeDialog } from '@/components/ui/dialogActions';
import { useBarnOverview } from '@/hooks/queries/tenant/useBarns';
import { useRecordOwnerReading } from '@/hooks/queries/tenant/useCattleTwin';
import { useHealthSigns } from '@/hooks/queries/tenant/useHealthCases';
import { FEVER_AT, parseDecimal } from '@/modules/tenant/barns/selfIntake/rows';
import { useDialogDraft } from '@/hooks/useDialogDraft';

export interface OwnerReadingDialogProps {
  cattleId: string;
  code: string;
  currentBarnId?: string | null;
  onClose: () => void;
  onDone?: (message: string) => void;
}

interface FieldIssue {
  id: string;
  label: string;
  targetId: string;
}

/**
 * Đợt 1c (5.8): Owner self-recorded readings for any active cow — weight, temperature, and condition using the shared
 * ConditionPicker (locks Khoẻ at ≥ 39,5 °C; prompts isolation barn on contagious signs). Strictly no photo upload.
 */
export const OwnerReadingDialog: React.FC<OwnerReadingDialogProps> = ({
  cattleId,
  code,
  currentBarnId,
  onClose,
  onDone,
}) => {
  const { t } = useLingui();
  const draft = useDialogDraft(`owner-reading:${cattleId}`);
  const save = useRecordOwnerReading(cattleId);
  const overviewQuery = useBarnOverview();
  const { data: signsData } = useHealthSigns();
  const keyRef = useRef<string>(newIdempotencyKey());

  const [weightText, setWeightText] = draft.useField('weightText', '');
  const [tempText, setTempText] = draft.useField('tempText', '');
  const [condition, setCondition] = draft.useField<Condition>('condition', UNASSESSED);
  const [isolationBarnId, setIsolationBarnId] = draft.useField<string>('isolationBarnId', '');
  const [note, setNote] = draft.useField('note', '');
  const [attempted, setAttempted] = useState(false);
  const [serverFieldError, setServerFieldError] = useState<{
    healthy?: string;
    isolation?: string;
    general?: string;
  }>({});

  const contagiousCodes = useMemo(
    () => new Set((signsData ?? []).filter((s) => s.contagious).map((s) => s.code)),
    [signsData],
  );

  const isolationBarns = useMemo(
    () =>
      (overviewQuery.data?.barns ?? [])
        .filter((b) => b.status === 'ACTIVE' && b.layout?.purpose === 'ISOLATION')
        .map((b) => ({
          id: b.id,
          name: b.name,
          free: Math.max(0, b.capacity - b.occupancy),
        }))
        .filter((b) => b.free > 0 && b.id !== currentBarnId),
    [overviewQuery.data, currentBarnId],
  );

  const weightVal = parseDecimal(weightText);
  const tempVal = parseDecimal(tempText);
  const fever = tempVal != null && tempVal >= FEVER_AT;

  const weightBad =
    weightText.trim() !== '' && (weightVal == null || weightVal < 30 || weightVal > 1500);
  const tempBad = tempText.trim() !== '' && (tempVal == null || tempVal < 30 || tempVal > 45);
  const wellWithFever = fever && condition.well;
  const hasCondition = condition.well || condition.signs.length > 0 || condition.extra.length > 0;
  const hasContagious = condition.signs.some((s) => contagiousCodes.has(s));
  const emptyAll = weightText.trim() === '' && tempText.trim() === '' && !hasCondition;

  const issues = useMemo<FieldIssue[]>(() => {
    const out: FieldIssue[] = [];
    if (weightBad) out.push({ id: 'weight', label: t`Cân nặng`, targetId: 'owner-reading-weight' });
    if (tempBad) out.push({ id: 'temp', label: t`Nhiệt độ`, targetId: 'owner-reading-temp' });
    if (wellWithFever || serverFieldError.healthy) {
      out.push({ id: 'healthy', label: t`Tình trạng`, targetId: 'owner-reading-condition' });
    }
    if (serverFieldError.isolation) {
      out.push({ id: 'iso', label: t`Chuồng cách ly`, targetId: 'owner-reading-isolation' });
    }
    if (attempted && emptyAll) {
      out.push({ id: 'empty', label: t`Thông số`, targetId: 'owner-reading-weight' });
    }
    return out;
  }, [weightBad, tempBad, wellWithFever, serverFieldError, attempted, emptyAll, t]);

  const focusField = (id: string) => {
    const el = document.getElementById(id);
    if (el && 'focus' in el && typeof el.focus === 'function') el.focus();
  };

  const handleTempChange = (next: string) => {
    setServerFieldError({});
    setTempText(next);
    const parsed = parseDecimal(next);
    if (parsed != null && parsed >= FEVER_AT) {
      setCondition((prev) => settle(prev, true));
    }
  };

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setAttempted(true);
    setServerFieldError({});
    if (weightBad || tempBad || wellWithFever || emptyAll) {
      const firstId = weightBad
        ? 'owner-reading-weight'
        : tempBad
          ? 'owner-reading-temp'
          : wellWithFever
            ? 'owner-reading-condition'
            : 'owner-reading-weight';
      focusField(firstId);
      return;
    }

    const healthyVal = conditionHealthy(condition);
    try {
      await save.mutateAsync({
        key: keyRef.current,
        body: {
          weightKg: weightVal,
          temperature: tempVal,
          healthy: healthyVal,
          signs: condition.signs,
          otherSigns: condition.extra,
          isolationBarnId: hasContagious && isolationBarnId ? isolationBarnId : null,
          note: note.trim() || null,
        },
      });
      draft.clear();
      onDone?.(t`Đã ghi thông số cho ${code}`);
      (e.target as HTMLElement).closest('dialog')?.close();
    } catch (err) {
      if (err instanceof ApiError) {
        const raw = err.serverMessage ?? '';
        if (raw.startsWith('healthy:')) {
          setServerFieldError({ healthy: t`Đang sốt hoặc có dấu hiệu, không chọn Khoẻ được.` });
          focusField('owner-reading-condition');
          return;
        }
        if (raw.startsWith('isolationBarnId:')) {
          setServerFieldError({
            isolation: t`Chuồng cách ly không còn chỗ trống hoặc không hợp lệ.`,
          });
          focusField('owner-reading-isolation');
          return;
        }
        setServerFieldError({ general: err.message });
        return;
      }
      setServerFieldError({ general: t`Chưa lưu được. Kiểm tra kết nối mạng rồi thử lại.` });
    }
  };

  const issueCount = issues.length;

  return (
    <Dialog
      title={t`Ghi thông số · ${code}`}
      onClose={onClose}
      width="540px"
      tone="plain"
      as="form"
      onSubmit={(e) => void handleSubmit(e)}
      footer={
        <div className="flex w-full flex-wrap items-center justify-between gap-3">
          <div className="min-w-0 flex-1">
            {issueCount > 0 ? (
              <p
                role="alert"
                className="m-0 flex flex-wrap items-center gap-x-1.5 text-[13px] font-semibold text-danger"
              >
                <span>{t`Còn ${issueCount} chỗ cần sửa:`}</span>
                {issues.map((issue, idx) => (
                  <React.Fragment key={issue.id}>
                    {idx > 0 && <span aria-hidden>·</span>}
                    <button
                      type="button"
                      onClick={() => focusField(issue.targetId)}
                      className="cursor-pointer border-0 bg-transparent p-0 text-[13px] font-semibold text-danger underline underline-offset-2"
                    >
                      {issue.label}
                    </button>
                  </React.Fragment>
                ))}
              </p>
            ) : serverFieldError.general ? (
              <p role="alert" className="m-0 text-[13px] font-semibold text-danger">
                {serverFieldError.general}
              </p>
            ) : (
              <span className="text-[12.5px] text-ink-muted">
                {t`Có hiệu lực ngay · không ảnh`}
              </span>
            )}
          </div>
          <div className="flex items-center gap-2">
            <Button type="button" onClick={closeDialog} variant="secondary" size="compact">
              {t`Huỷ`}
            </Button>
            <Button
              type="submit"
              variant="brand"
              size="compact"
              disabled={save.isPending || weightBad || tempBad || wellWithFever}
            >
              <ClipboardPlus className="h-4 w-4" aria-hidden />
              {save.isPending ? t`Đang lưu…` : t`Lưu thông số`}
            </Button>
          </div>
        </div>
      }
    >
      <div className="flex flex-col gap-4">
        <div className="grid grid-cols-2 gap-3">
          <label className="flex flex-col gap-1.5">
            <FieldLabel as="span">{t`Cân nặng (kg)`}</FieldLabel>
            <Input
              id="owner-reading-weight"
              inputMode="decimal"
              autoFocus
              aria-invalid={weightBad || (attempted && emptyAll) || undefined}
              value={weightText}
              onChange={(e) => {
                setServerFieldError({});
                setWeightText(e.target.value);
              }}
              placeholder={t`Nhập cân nặng`}
              className={`font-mono tabular-nums ${weightBad ? 'border-danger' : ''}`}
            />
            {weightBad && (
              <span className="text-[12px] font-medium text-danger">{t`Từ 30 đến 1.500 kg`}</span>
            )}
          </label>

          <label className="flex flex-col gap-1.5">
            <FieldLabel as="span">{t`Nhiệt độ (°C)`}</FieldLabel>
            <Input
              id="owner-reading-temp"
              inputMode="decimal"
              aria-invalid={tempBad || undefined}
              value={tempText}
              onChange={(e) => handleTempChange(e.target.value)}
              placeholder="—"
              className={`font-mono tabular-nums ${tempBad ? 'border-danger text-danger' : fever ? 'text-danger' : ''}`}
            />
            {tempBad && (
              <span className="text-[12px] font-medium text-danger">{t`Từ 30 đến 45 °C`}</span>
            )}
          </label>
        </div>

        <div className="flex flex-col gap-1.5">
          <FieldLabel as="span">{t`Tình trạng`}</FieldLabel>
          <ConditionPicker
            id="owner-reading-condition"
            value={condition}
            onChange={(next) => {
              setServerFieldError({});
              setCondition(next);
              const stillContagious = next.signs.some((s) => contagiousCodes.has(s));
              if (!stillContagious) setIsolationBarnId('');
            }}
            wellLocked={fever}
            invalid={Boolean(serverFieldError.healthy || wellWithFever)}
          />
          {(serverFieldError.healthy || wellWithFever) && (
            <span className="text-[12px] font-medium text-danger">
              {serverFieldError.healthy ?? t`Đang sốt, không chọn Khoẻ được`}
            </span>
          )}
        </div>

        {hasContagious && (
          <div className="flex flex-col gap-1.5 rounded-xl bg-[#d97706]/8 px-3.5 py-2.5">
            <span className="inline-flex items-center gap-1.5 text-[13px] font-semibold text-[#b45309] dark:text-[#fbbf24]">
              <ShieldAlert className="h-4 w-4 shrink-0" aria-hidden />
              {t`Có dấu hiệu dễ lây · chuyển sang chuồng cách ly?`}
            </span>
            {isolationBarns.length === 0 ? (
              <span className="text-[12.5px] text-ink-muted">
                {t`Trại chưa có chuồng cách ly còn chỗ.`}
              </span>
            ) : (
              <Select
                id="owner-reading-isolation"
                aria-label={t`Chuồng cách ly`}
                value={isolationBarnId}
                onChange={(val) => {
                  setServerFieldError({});
                  setIsolationBarnId(val);
                }}
                options={[
                  { value: '', label: t`Không chuyển` },
                  ...isolationBarns.map((iso) => {
                    const isoName = iso.name;
                    const isoFree = iso.free;
                    return {
                      value: iso.id,
                      label: t`${isoName} (còn ${isoFree} chỗ)`,
                    };
                  }),
                ]}
                size="sm"
                className="h-9 w-full text-[13.5px] font-semibold"
              />
            )}
            {serverFieldError.isolation && (
              <span className="text-[12px] font-medium text-danger">
                {serverFieldError.isolation}
              </span>
            )}
          </div>
        )}

        <label className="flex flex-col gap-1.5">
          <FieldLabel as="span">{t`Ghi chú`}</FieldLabel>
          <Input
            value={note}
            maxLength={500}
            onChange={(e) => setNote(e.target.value)}
            placeholder={t`Nhập ghi chú`}
          />
        </label>

        {attempted && emptyAll && (
          <p role="alert" className="m-0 text-[12.5px] font-medium text-danger">
            {t`Nhập ít nhất một thông số (cân nặng, nhiệt độ hoặc tình trạng).`}
          </p>
        )}
      </div>
    </Dialog>
  );
};
