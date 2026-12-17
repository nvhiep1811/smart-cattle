import { Trans, useLingui } from '@lingui/react/macro';
import { useQueryClient } from '@tanstack/react-query';
import { useRef, useState } from 'react';
import { ApiError, newIdempotencyKey } from '@/api/http';
import {
  createRehireInvitation,
  revokeWorkerInvitation,
  type EmploymentInvitation,
  type Worker,
} from '@/api/tenant/workers';
import { Button } from '@/components/ui/Button';
import { Dialog } from '@/components/ui/Dialog';
import { closeDialog } from '@/components/ui/dialogActions';
import { FieldLabel, Input } from '@/components/ui/Input';
import { useFarmSession } from '@/hooks/useFarmSession';
import { workerKeys } from '@/hooks/queries/tenant/useWorkers';
import { nameOf, todayIso } from '../staffLabels';

export function RehireDialog({ worker, onClose }: { worker: Worker; onClose: () => void }) {
  const { t, i18n } = useLingui();
  const { currentFarmId } = useFarmSession();
  const cache = useQueryClient();
  const [start, setStart] = useState(todayIso);
  const [reason, setReason] = useState('');
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);
  const [issued, setIssued] = useState<EmploymentInvitation | null>(null);
  const attempt = useRef<{ body: string; key: string } | null>(null);
  const name = nameOf(worker);
  const canInvite = !worker.invitationPending && worker.state === 'LEFT' && !!worker.username;
  if (worker.farmId !== currentFarmId) return null;

  const submit = async () => {
    if (busy || !canInvite || !reason.trim() || !start) return;
    setBusy(true);
    setError('');
    try {
      if (issued) {
        await revokeWorkerInvitation(worker.farmId, issued.id);
        onClose();
      } else {
        const body = JSON.stringify([worker.id, worker.version, start, reason.trim()]);
        if (attempt.current?.body !== body) attempt.current = { body, key: newIdempotencyKey() };
        // Keep the one-time code in this dialog only, never in the query cache.
        setIssued(await createRehireInvitation(worker, start, reason, attempt.current.key));
      }
      void cache.invalidateQueries({ queryKey: workerKeys.entitlements(worker.farmId) });
    } catch (err) {
      if (err instanceof ApiError && err.status === 409)
        void cache.invalidateQueries({ queryKey: workerKeys.all(worker.farmId) });
      setError(
        err instanceof ApiError && err.status === 404
          ? t`Không thể dùng lời mời. Hãy kiểm tra với quản trị viên.`
          : err instanceof ApiError && err.code === 'SUBSCRIPTION_LIMIT_EXCEEDED'
            ? t`Gói đã hết chỗ nhân viên.`
            : err instanceof ApiError && err.status === 409
              ? t`Hồ sơ đã thay đổi. Đóng và mở lại để kiểm tra.`
              : err instanceof ApiError
                ? err.message
                : t`Không thực hiện được. Thử lại sau.`,
      );
    } finally {
      setBusy(false);
    }
  };

  return (
    <Dialog
      title={t`Mời ${name} làm việc lại`}
      as={issued ? undefined : 'form'}
      onSubmit={(event) => {
        event.preventDefault();
        if (!issued) void submit();
      }}
      onClose={onClose}
      footer={
        <>
          <Button
            type="button"
            variant="secondary"
            size="compact"
            disabled={busy}
            onClick={closeDialog}
          >
            <Trans>Đóng</Trans>
          </Button>
          {canInvite && (
            <Button
              key={issued ? 'revoke' : 'issue'}
              type={issued ? 'button' : 'submit'}
              onClick={issued ? () => void submit() : undefined}
              size="compact"
              variant={issued ? 'danger' : 'brand'}
              disabled={busy || !start || !reason.trim()}
            >
              {issued ? t`Thu hồi lời mời` : t`Tạo mã mời`}
            </Button>
          )}
        </>
      }
    >
      <div className="grid gap-4 text-sm text-ink">
        {!canInvite ? (
          <p>
            <Trans>Nhân viên cần có tài khoản đã kích hoạt để nhận lời mời.</Trans>
          </p>
        ) : issued ? (
          <div role="status" className="grid gap-3">
            {issued.code ? (
              <>
                <strong className="select-all text-center font-mono text-2xl tracking-wider">
                  {issued.code}
                </strong>
                <p>
                  <Trans>
                    Mã chỉ hiện một lần. Gửi riêng cho nhân viên để họ chọn “Có mã mời làm việc?”
                    khi đăng nhập ứng dụng.
                  </Trans>
                </p>
              </>
            ) : (
              <p>
                <Trans>
                  Mã đã được cấp và không thể xem lại. Nếu mất mã, hãy thu hồi lời mời rồi tạo mã
                  mới.
                </Trans>
              </p>
            )}
            <p>
              <Trans>Hết hạn:</Trans> {new Date(issued.expiresAt).toLocaleString(i18n.locale)}
            </p>
          </div>
        ) : (
          <>
            <p>
              <Trans>
                Lời mời giữ một chỗ trong 24 giờ. Nhân viên chỉ làm việc lại sau khi đồng ý. Giao
                chuồng sau khi họ nhận lời.
              </Trans>
            </p>
            <label>
              <FieldLabel as="span">
                <Trans>Ngày bắt đầu</Trans>
              </FieldLabel>
              <Input
                type="date"
                value={start}
                required
                disabled={busy}
                onChange={(e) => setStart(e.target.value)}
              />
            </label>
            <label>
              <FieldLabel as="span">
                <Trans>Lý do mời lại</Trans>
              </FieldLabel>
              <Input
                value={reason}
                required
                maxLength={500}
                disabled={busy}
                onChange={(e) => setReason(e.target.value)}
              />
            </label>
          </>
        )}
        {error && (
          <p role="alert" className="text-danger">
            {error}
          </p>
        )}
      </div>
    </Dialog>
  );
}
