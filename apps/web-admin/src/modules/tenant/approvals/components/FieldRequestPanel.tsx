import { t } from '@lingui/core/macro';
import { useLingui } from '@lingui/react/macro';
import React, { useMemo, useState } from 'react';
import { ApiError } from '@/api/http';
import type { FieldRequest } from '@/api/tenant/fieldRequests';
import { Button } from '@/components/ui/Button';
import { IosRow, IosSection } from '@/components/ui/IosPanel';
import { useDecideFieldRequest } from '@/hooks/queries/tenant/useFieldRequests';
import { usePlanDay } from '@/hooks/queries/tenant/useTaskPlan';
import { useWorkers } from '@/hooks/queries/tenant/useWorkers';
import { CarePanelHeader } from '@/modules/tenant/lots/components/CareDayPanel';
import { PersonPicker } from '@/modules/tenant/tasks/components/PersonPicker';
import { peopleOf } from '@/modules/tenant/tasks/dayModel';
import { requestTitle, statusText, TYPE_LOOK } from '../fieldRequestLabels';
import { localOf } from '../reviewLabels';

// Design: "SmartCattle Cổng trang trại" · FieldReview "Yêu cầu" (v267) — a worker's typed request and the owner's one
// decision: hand the move to a person (the owner picks, nothing is suggested), confirm a move the worker already made
// at the time they gave, acknowledge a supply, or reject with a reason. A handed-out move then goes like any move:
// the worker's hand-in shows the cows in the new barn, the owner's acceptance moves them and closes the request.

const pad = (n: number) => String(n).padStart(2, '0');
/** A move is planned for about half an hour (as the board plans it). */
const MINUTES = 30;
const local = (d: Date) =>
  `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}:00`;

/** Local business date-times ("2026-11-10T14:05:00") and UTC instants alike, as "14:05 10/11". */
const hm = (at: string | null | undefined) => {
  if (!at) return '—';
  const local = /Z$|[+-]\d\d:\d\d$/.test(at) ? localOf(at)! : at;
  return `${local.slice(11, 16)} ${local.slice(8, 10)}/${local.slice(5, 7)}`;
};

const failText = (e: unknown) =>
  e instanceof ApiError && e.code === 'WORK_TASK_TIME_CONFLICT'
    ? t`Người này đã có việc trùng giờ. Chọn người hoặc giờ khác.`
    : e instanceof ApiError && e.status === 409
      ? t`Yêu cầu vừa thay đổi. Tải lại rồi thử lại.`
      : e instanceof Error
        ? e.message
        : t`Chưa lưu được. Thử lại.`;

export const FieldRequestPanel: React.FC<{
  request: FieldRequest;
  today: string;
  position: string;
  onDecided: () => void;
}> = ({ request: r, today, position, onDecided }) => {
  const { t } = useLingui();
  const decide = useDecideFieldRequest();
  const { work } = usePlanDay(today);
  const workers = useWorkers();
  const people = useMemo(
    () => peopleOf(workers.data?.items ?? [], work.data ?? []),
    [workers.data, work.data],
  );
  const now = new Date();
  const soon = Math.ceil((now.getHours() * 60 + now.getMinutes() + 1) / 15) * 15;
  const [time, setTime] = useState(`${pad(Math.floor(soon / 60) % 24)}:${pad(soon % 60)}`);
  const [rejecting, setRejecting] = useState(false);
  const [reason, setReason] = useState('');
  const from = Number(time.slice(0, 2)) * 60 + Number(time.slice(3, 5));
  const look = TYPE_LOOK[r.type];
  const Icon = look.icon;
  const pending = r.status === 'PENDING';
  const moved = !!r.alreadyMovedAt;
  const run = (decision: Parameters<typeof decide.mutate>[0]['decision']) =>
    decide.mutate({ request: r, decision }, { onSuccess: onDecided });
  const requester = r.requesterName;
  const sent = hm(r.createdAt);

  return (
    <>
      <CarePanelHeader
        tile={<Icon className="h-[22px] w-[22px]" aria-hidden />}
        title={requestTitle(r)}
        sub={t`${requester} · gửi ${sent} · ${position}`}
      />
      <div className="flex min-h-0 flex-1 flex-col gap-5 overflow-y-auto p-4">
        <IosSection title={t`Yêu cầu`}>
          <IosRow label={t`Trạng thái`}>{statusText(r)}</IosRow>
          {r.type !== 'SUPPLY' &&
            r.cattle.map((c) => (
              <IosRow key={c.cattleId} label={c.code}>
                {c.fromBarnName ?? '—'} → {r.toBarnName ?? '—'}
              </IosRow>
            ))}
          {moved && <IosRow label={t`Nhân viên đã chuyển lúc`}>{hm(r.alreadyMovedAt)}</IosRow>}
          <IosRow label={t`Mức`}>
            {r.urgency === 'URGENT' ? t`Khẩn` : r.urgency === 'HIGH' ? t`Gấp` : t`Thường`}
          </IosRow>
          <div className="flex flex-col gap-1 px-4 py-2.5 text-[14.5px]">
            <span className="text-ink-muted">{t`Lý do`}</span>
            <span className="text-ink">{r.reason}</span>
          </div>
        </IosSection>

        {!pending && (
          <IosSection title={t`Quyết định`}>
            <IosRow label={t`Lúc`}>{hm(r.decidedAt ?? r.updatedAt)}</IosRow>
            {r.recordedMovedAt && (
              <IosRow label={t`Ghi chuyển lúc`}>{hm(r.recordedMovedAt)}</IosRow>
            )}
            {r.decisionNote && <IosRow label={t`Ghi chú`}>{r.decisionNote}</IosRow>}
            {r.status === 'ASSIGNED' && (
              <p className="m-0 px-4 py-2.5 text-[13px] text-ink-muted">
                {t`Nhân viên làm xong và gửi lại, bò sang chuồng mới khi bạn duyệt ở tab Chờ duyệt.`}
              </p>
            )}
          </IosSection>
        )}

        {pending && r.type !== 'SUPPLY' && !moved && !rejecting && (
          <IosSection title={t`Duyệt và giao việc`}>
            <div className="flex min-h-14 flex-wrap items-center gap-3 px-4 py-2.5">
              <span className="min-w-0 flex-1 text-[14px] text-ink-muted">{t`Bạn chọn người làm`}</span>
              <input
                type="time"
                value={time}
                onChange={(e) => setTime(e.target.value)}
                aria-label={t`Giờ bắt đầu`}
                className="h-9 rounded-[9px] border-0 bg-surface-sunken px-2.5 text-[14px] text-ink outline-none focus-visible:outline-2 focus-visible:outline-focus"
              />
              <PersonPicker
                people={people}
                suggestedId={null}
                from={from}
                to={from + MINUTES}
                nowMin={now.getHours() * 60 + now.getMinutes()}
                primary
                busy={decide.isPending}
                label={t`Giao việc lúc ${time}`}
                onPick={(membershipId) => {
                  const start = new Date(`${today}T${time}:00`);
                  run({
                    kind: 'assign',
                    membershipId,
                    scheduledAt: local(start),
                    busyUntil: local(new Date(start.getTime() + MINUTES * 60_000)),
                  });
                }}
              />
            </div>
          </IosSection>
        )}

        {rejecting && (
          <IosSection title={t`Từ chối`}>
            <label className="flex flex-col gap-1.5 px-4 py-2.5">
              <span className="text-[13px] text-ink-muted">{t`Lý do (nhân viên đọc được)`}</span>
              <textarea
                value={reason}
                placeholder={t`Nhập lý do`}
                rows={3}
                maxLength={500}
                onChange={(e) => setReason(e.target.value)}
                className="resize-none rounded-[9px] border-0 bg-surface-sunken px-3 py-2 text-[14px] text-ink outline-none focus-visible:outline-2 focus-visible:outline-focus"
              />
            </label>
          </IosSection>
        )}
      </div>

      {decide.isError && (
        <p role="alert" className="m-0 shrink-0 px-4 pb-2 text-[13px] font-semibold text-danger">
          {failText(decide.error)}
        </p>
      )}
      {pending && (
        <footer className="flex shrink-0 gap-3 border-t border-line p-4">
          {rejecting ? (
            <>
              <Button
                variant="secondary"
                size="compact"
                className="flex-1"
                onClick={() => setRejecting(false)}
              >
                {t`Quay lại`}
              </Button>
              <Button
                variant="danger"
                size="compact"
                className="flex-[1.4]"
                disabled={!reason.trim() || decide.isPending}
                onClick={() => run({ kind: 'reject', reason: reason.trim() })}
              >
                {t`Từ chối yêu cầu`}
              </Button>
            </>
          ) : (
            <>
              <Button
                variant="secondary"
                size="compact"
                className="flex-1 text-danger!"
                onClick={() => setRejecting(true)}
              >
                {t`Từ chối`}
              </Button>
              {r.type === 'SUPPLY' ? (
                <Button
                  variant="brand"
                  size="compact"
                  className="flex-[1.4]"
                  disabled={decide.isPending}
                  onClick={() => run({ kind: 'order' })}
                >
                  {t`Đã đặt mua`}
                </Button>
              ) : moved ? (
                <Button
                  variant="brand"
                  size="compact"
                  className="flex-[1.4]"
                  disabled={decide.isPending}
                  onClick={() => run({ kind: 'record' })}
                >
                  {t`Xác nhận đã chuyển`}
                </Button>
              ) : null}
            </>
          )}
        </footer>
      )}
    </>
  );
};
