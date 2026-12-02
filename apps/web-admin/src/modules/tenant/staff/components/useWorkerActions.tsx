import { useLingui } from '@lingui/react/macro';
import React, { useState } from 'react';
import {
  KeyRound,
  Lock,
  LockOpen,
  LogOut,
  PenLine,
  QrCode,
  RotateCcw,
  Smartphone,
  User,
} from 'lucide-react';
import type { Worker } from '@/api/tenant/workers';
import {
  useRehireWorker,
  useSetWorkerActive,
  useSignOutWorker,
} from '@/hooks/queries/tenant/useWorkers';
import { nameOf } from '../staffLabels';
import { OffboardDialog } from './OffboardDialog';
import { ActivationDialog, ConfirmDialog, ResetCodeDialog } from './StaffDialogs';
import { SyncHistoryDialog } from './SyncHistoryDialog';
import { WorkerFormDialog } from './WorkerFormDialog';
import type { MenuItem } from './WorkerRowMenu';

export type WorkerAction =
  | 'edit'
  | 'activate'
  | 'resetPassword'
  | 'offboard'
  | 'suspend'
  | 'restore'
  | 'rehire'
  | 'signout'
  | 'syncHistory';

/**
 * One place for every worker action: the "…" menu items and the dialog each one opens. `onDone` hears what a
 * finished action did, in words, so the page can say so.
 */
export const useWorkerActions = (onOffboarded?: () => void, onDone?: (text: string) => void) => {
  const { t } = useLingui();
  const [current, setCurrent] = useState<{ action: WorkerAction; worker: Worker } | null>(null);
  const setActive = useSetWorkerActive();
  const rehire = useRehireWorker();
  const signOut = useSignOutWorker();
  const open = (action: WorkerAction, worker: Worker) => setCurrent({ action, worker });
  const close = () => setCurrent(null);

  const menu = (w: Worker, view?: () => void): MenuItem[] => {
    const items: MenuItem[] = [];
    if (view) items.push({ label: t`Xem hồ sơ`, icon: User, onSelect: view });
    items.push({ label: t`Sửa thông tin`, icon: PenLine, onSelect: () => open('edit', w) });
    if (w.state === 'INVITED' || w.state === 'INVITE_EXPIRED')
      items.push({ label: t`Mã kích hoạt`, icon: QrCode, onSelect: () => open('activate', w) });
    if (w.state === 'ACTIVE') {
      items.push({
        label: t`Mã đặt lại mật khẩu`,
        icon: KeyRound,
        onSelect: () => open('resetPassword', w),
      });
      items.push({
        label: t`Đăng xuất điện thoại`,
        icon: Smartphone,
        onSelect: () => open('signout', w),
      });
      items.push({ label: t`Tạm khoá`, icon: Lock, onSelect: () => open('suspend', w) });
    }
    if (w.state === 'SUSPENDED')
      items.push({ label: t`Mở khoá`, icon: LockOpen, onSelect: () => open('restore', w) });
    if (w.state === 'LEFT')
      items.push({
        label: t`Nhận lại làm việc`,
        icon: RotateCcw,
        onSelect: () => open('rehire', w),
      });
    else
      items.push({
        label: t`Cho nghỉ việc`,
        icon: LogOut,
        danger: true,
        onSelect: () => open('offboard', w),
      });
    return items;
  };

  let node: React.ReactNode = null;
  if (current) {
    const w = current.worker;
    const name = nameOf(w);
    switch (current.action) {
      case 'edit':
        node = (
          <WorkerFormDialog
            worker={w}
            onClose={close}
            onSaved={() => onDone?.(t`Đã lưu thông tin ${name}.`)}
          />
        );
        break;
      case 'activate':
        node = <ActivationDialog worker={w} onClose={close} />;
        break;
      case 'resetPassword':
        node = <ResetCodeDialog worker={w} onClose={close} />;
        break;
      case 'offboard':
        node = (
          <OffboardDialog
            worker={w}
            onClose={close}
            onDone={() => {
              onOffboarded?.();
              onDone?.(t`${name} đã nghỉ việc.`);
            }}
          />
        );
        break;
      case 'suspend':
        node = (
          <ConfirmDialog
            title={t`Tạm khoá ${name}?`}
            body={t`Nhân viên không vào được dữ liệu trang trại cho tới khi mở khoá. Mọi bản ghi vẫn được giữ.`}
            confirm={t`Tạm khoá`}
            icon={Lock}
            danger
            onConfirm={async () => {
              await setActive.mutateAsync({ id: w.id, active: false, version: w.version });
              onDone?.(t`Đã tạm khoá ${name}.`);
            }}
            onClose={close}
          />
        );
        break;
      case 'restore':
        node = (
          <ConfirmDialog
            title={t`Mở khoá ${name}?`}
            body={t`Nhân viên đăng nhập và làm việc lại như trước.`}
            confirm={t`Mở khoá`}
            icon={LockOpen}
            onConfirm={async () => {
              await setActive.mutateAsync({ id: w.id, active: true, version: w.version });
              onDone?.(t`Đã mở khoá ${name}.`);
            }}
            onClose={close}
          />
        );
        break;
      case 'rehire':
        node = (
          <ConfirmDialog
            title={t`Nhận lại ${name}?`}
            body={
              w.invitationPending
                ? t`Nhân viên chưa từng đặt mật khẩu: tạo mã kích hoạt mới sau khi nhận lại.`
                : t`Nhân viên đăng nhập lại bằng mật khẩu cũ. Giao chuồng trong phần Sửa thông tin.`
            }
            confirm={t`Nhận lại làm việc`}
            icon={RotateCcw}
            onConfirm={async () => {
              await rehire.mutateAsync({ id: w.id, version: w.version });
              onDone?.(t`Đã nhận lại ${name}.`);
            }}
            onClose={close}
          />
        );
        break;
      case 'signout':
        node = (
          <ConfirmDialog
            title={t`Đăng xuất khỏi điện thoại?`}
            body={t`${name} cần đăng nhập lại bằng mật khẩu. Dùng khi mất máy hoặc đổi máy.`}
            confirm={t`Đăng xuất`}
            icon={Smartphone}
            danger
            onConfirm={async () => {
              await signOut.mutateAsync(w.id);
              onDone?.(t`Đã đăng xuất ${name} khỏi điện thoại.`);
            }}
            onClose={close}
          />
        );
        break;
      case 'syncHistory':
        node = (
          <SyncHistoryDialog
            worker={w}
            onSignOut={() => open('signout', w)}
            onClose={close}
          />
        );
        break;
    }
  }

  return { open, menu, node };
};
