import { useLingui } from '@lingui/react/macro';
import { t } from '@lingui/core/macro';
import type { Readings } from '@/api/tenant/taskAcceptance';
import React from 'react';
import { ChevronRight, Paperclip, ShieldPlus, Sparkles } from 'lucide-react';
import { Link } from 'react-router-dom';
import { IosRow, IosSection } from '@/components/ui/IosPanel';
import { useStepPhotos, useTaskReadings } from '@/hooks/queries/tenant/useTaskReviews';
import { useCattleTwin } from '@/hooks/queries/tenant/useCattleTwin';
import { decimal } from '../../barns/barnLabels';
import { ConditionRow } from '@/components/domain/ConditionRow';
import { PhotoPile, type PileShot } from '@/components/domain/PhotoPile';
import { readingsShots } from '@/components/domain/skinShots';

/** 452 → "452", 452.5 → "452,5". */
const kg = (v: number) => v.toLocaleString('vi-VN', { maximumFractionDigits: 1 });

/** Red from high fever (40.0 °C), amber for fever (39.5–39.9 °C), plain ink for normal temperature. */
const tempTone = (c: number) =>
  c >= 40 ? 'text-danger' : c >= 39.5 ? 'text-[#b45309] dark:text-[#fbbf24]' : 'text-ink';

/**
 * "Cập nhật thông số" sent for review: what the worker measured of the cow (temperature, weight against its last,
 * signs, note), what they did when the readings were urgent (sent at once, or held and why), and every skin photo with
 * what the AI saw. Accepting puts it all in the cow's record; sending it back refuses it. Work handed in without
 * readings shows nothing here.
 */
export const ReadingsReview: React.FC<{
  taskId: string;
  /** Shown in a health case (Sổ bệnh): the cow is the case's, so its row goes; the readings say when and whether decided. */
  inCase?: boolean;
  /** The review panel says what the worker did when urgent in its own Thông tin block; leave it out here. */
  urgencyElsewhere?: boolean;
}> = ({ taskId, inCase = false, urgencyElsewhere = false }) => {
  const { t } = useLingui();
  const readings = useTaskReadings(taskId);
  const photos = useStepPhotos(taskId);
  if (!readings.data) return null;
  const r = readings.data;
  const code = r.cattleCode;
  const gain = r.weightKg != null && r.lastWeightKg != null ? r.weightKg - r.lastWeightKg : null;
  const seen = [...r.signLabels, ...r.otherSigns];
  // One pile, as the worker made it: the cow where it was taken first, then what the AI read, then what went along.
  const files = (index: number) => photos.data?.find((p) => p.index === index)?.files ?? [];
  const shots: PileShot[] = [
    ...files(1).map((f): PileShot => ({ key: f.id, kind: 'proof', downloadPath: f.downloadPath })),
    ...readingsShots(r, files(0)),
  ];
  const pile = shots.length;
  const kinds = [
    {
      key: 'ai',
      Icon: Sparkles,
      label: t`Ảnh AI cận da`,
      n: shots.filter((x) => x.kind === 'ai').length,
    },
    {
      key: 'proof',
      Icon: ShieldPlus,
      label: t`Ảnh tách bò`,
      n: shots.filter((x) => x.kind === 'proof').length,
    },
    {
      key: 'plain',
      Icon: Paperclip,
      label: t`Ảnh kèm`,
      n: shots.filter((x) => x.kind === 'plain').length,
    },
  ].filter((k) => k.n > 0);
  const hour = r.measuredAt.slice(11, 16);
  const day = `${r.measuredAt.slice(8, 10)}/${r.measuredAt.slice(5, 7)}`;
  const decided = r.state === 'ACCEPTED' ? t`đã duyệt` : t`chờ duyệt`;
  return (
    <>
      {!urgencyElsewhere && (r.choice || r.recheckOf) && (
        <IosSection title={r.recheckOf ? t`Kiểm tra lại` : t`Tách bò`}>
          <UrgencyRows readings={r} />
        </IosSection>
      )}
      {/* Every reading has its row, so what was not measured shows as such instead of vanishing. */}
      <IosSection title={inCase ? t`Thông số · ${hour} ${day} · ${decided}` : t`Số đo`}>
        {/* Which cow, first: its tag, opening its record. */}
        {!inCase && (
          <Link
            to={`/app/cattle/${r.cattleId}`}
            className="flex min-h-14 items-center gap-3 px-4 py-2.5 no-underline hover:bg-surface-sunken focus-visible:outline-2 focus-visible:-outline-offset-2 focus-visible:outline-focus"
          >
            <span className="flex-1 text-[19px] font-bold tracking-[0.02em] text-ink tabular-nums">
              {code}
            </span>
            <span className="text-[13px] text-ink-muted">{t`Hồ sơ bò`}</span>
            <ChevronRight className="h-4 w-4 text-ink-placeholder" aria-hidden />
          </Link>
        )}
        <IosRow label={t`Nhiệt`}>
          {r.temperature != null ? (
            <span className={`tabular-nums ${tempTone(r.temperature)}`}>
              {decimal(r.temperature, 1)} °C
            </span>
          ) : (
            <Missing />
          )}
        </IosRow>
        <IosRow label={t`Cân`}>
          {r.weightKg != null ? (
            <>
              <span className="tabular-nums">{kg(r.weightKg)} kg</span>
              {gain != null && (
                <span
                  className={`ml-1.5 font-normal tabular-nums ${gain < 0 ? 'text-danger' : 'text-ink-muted'}`}
                >
                  {gain >= 0 ? '+' : '−'}
                  {kg(Math.abs(gain))}
                </span>
              )}
            </>
          ) : (
            <Missing />
          )}
        </IosRow>
        {/* Tình trạng: the signs the worker saw, Khoẻ when they said so, not healthy from the signals, else not assessed. */}
        {r.healthy === false && seen.length === 0 ? (
          // No sign ticked, but the server saw signs of illness (fever, the AI, weight lost): those are its state.
          <IosRow label={t`Tình trạng`}>
            <span className="text-danger">
              {signalWords(r.signals).join(', ') || t`Không khoẻ`}
            </span>
          </IosRow>
        ) : (
          <ConditionRow
            signs={r.signLabels}
            others={r.otherSigns}
            healthy={r.healthy === true}
            empty={<Missing />}
          />
        )}
        {r.note && (
          <IosRow label={t`Ghi chú`}>
            <span className="font-normal">{r.note}</span>
          </IosRow>
        )}
        {/* The photos are the evidence of these readings: one row like the others, opening the viewer. */}
        {pile > 0 && (
          <IosRow label={t`Ảnh`}>
            <span className="inline-flex items-center gap-3">
              <span className="inline-flex items-center gap-2.5 text-[13px] font-normal text-ink-muted tabular-nums">
                {kinds.map(({ key, Icon, n, label }) => (
                  <span key={key} title={label} className="inline-flex items-center gap-1">
                    <Icon className="h-3.5 w-3.5" aria-hidden />
                    {n}
                  </span>
                ))}
              </span>
              <PhotoPile compact shots={shots} title={t`${code} · ${pile} ảnh`} />
            </span>
          </IosRow>
        )}
      </IosSection>
    </>
  );
};

/**
 * What the worker did with urgent readings, worded the same wherever they show (review panel, sale, health case):
 * Trạng thái (separated at once / not sent), Vị trí cách ly (the isolation barn, or the cow's own barn when it was
 * separated where it stood), the reason when not sent, and the re-check.
 */
export const UrgencyRows: React.FC<{
  readings: Readings;
  /** False where the cow's state and place are said from elsewhere (a health case says where the cow is now). */
  place?: boolean;
}> = ({ readings: r, place = true }) => {
  const { t } = useLingui();
  const inPlace = r.separated?.mode === 'IN_PLACE';
  const cowBarn = useCattleTwin(inPlace && place ? r.cattleId : '').data?.barn?.name ?? null;
  const isolatedAt = r.separated ? (inPlace ? cowBarn : r.separated.barnName) : null;
  return (
    <>
      {/* Tách bò, the same four words everywhere: sent at once, held, kept apart otherwise, or not apart. */}
      {place && (
        <IosRow label={t`Tách bò`}>
          {r.choice === 'SEND' ? (
            <span className="text-danger">{t`Đã tách ngay`}</span>
          ) : r.choice === 'HOLD' ? (
            <span className="text-warning">{t`Không gửi`}</span>
          ) : r.separated ? (
            <span className="text-danger">{t`Đã tách`}</span>
          ) : (
            <span className="font-normal text-ink-muted">{t`Chưa tách`}</span>
          )}
        </IosRow>
      )}
      {place && r.separated && <IosRow label={t`Vị trí cách ly`}>{isolatedAt ?? '—'}</IosRow>}
      {r.reason && (
        <IosRow label={t`Lý do`}>
          <span className="font-normal">“{r.reason}”</span>
        </IosRow>
      )}
      {r.recheckTaskId && <IosRow label={t`Kiểm tra lại`}>{t`Đã giao`}</IosRow>}
      {r.recheckOf && r.recheckOutcome && (
        <IosRow label={t`Kết quả kiểm tra lại`}>
          <span className={r.recheckOutcome === 'SICK' ? 'text-danger' : 'text-brand-ink'}>
            {r.recheckOutcome === 'SICK' ? t`Vẫn bệnh` : t`Khoẻ`}
          </span>
        </IosRow>
      )}
    </>
  );
};

/** The signals the server saw, in words (the rule and its thresholds are the server's). */
const signalWords = (signals: Readings['signals']) =>
  (signals ?? []).flatMap((x) => {
    const v = x.value.replace('.', ',');
    switch (x.key) {
      case 'FEVER':
        return [Number(x.value) >= 40 ? t`Sốt cao ${v} °C` : t`Sốt ${v} °C`];
      case 'AI':
        return [
          x.strength === 'STRONG' ? t`AI nghi viêm da nổi cục ${v}%` : t`AI hơi nghi viêm da ${v}%`,
        ];
      case 'WEIGHT_DROP':
        return [t`Sụt ${v} kg`];
      default:
        return [];
    }
  });

/** A reading the worker did not take this time. */
const Missing: React.FC = () => {
  const { t } = useLingui();
  return (
    <span title={t`Không đo lần này`} className="font-normal text-ink-placeholder">
      —
    </span>
  );
};
