import React, { useState } from 'react';
import { Lock, LockOpen, LogOut, PenLine, QrCode, RotateCcw, Smartphone, User } from 'lucide-react';
import type { Worker } from '@/api/tenant/workers';
import {
  useRehireWorker,
  useSetWorkerActive,
  useSignOutWorker,
} from '@/hooks/queries/tenant/useWorkers';
import { nameOf } from '../staffLabels';
import { OffboardDialog } from './OffboardDialog';
import { ActivationDialog, ConfirmDialog } from './StaffDialogs';
import { WorkerFormDialog } from './WorkerFormDialog';
import type { MenuItem } from './WorkerRowMenu';

export type WorkerAction =
  'edit' | 'activate' | 'offboard' | 'suspend' | 'restore' | 'rehire' | 'signout';

/** One place for every worker action: the "…" menu items and the dialog each one opens. */
export const useWorkerActions = (onOffboarded?: () => void) => {
  const [current, setCurrent] = useState<{ action: WorkerAction; worker: Worker } | null>(null);
  const setActive = useSetWorkerActive();
  const rehire = useRehireWorker();
  const signOut = useSignOutWorker();
  const open = (action: WorkerAction, worker: Worker) => setCurrent({ action, worker });
  const close = () => setCurrent(null);

  const menu = (w: Worker, view?: () => void): MenuItem[] => {
    const items: MenuItem[] = [];
    if (view) items.push({ label: 'Xem hồ sơ', icon: User, onSelect: view });
    items.push({ label: 'Sửa thông tin', icon: PenLine, onSelect: () => open('edit', w) });
    if (w.state === 'INVITED' || w.state === 'INVITE_EXPIRED')
      items.push({ label: 'Mã kích hoạt', icon: QrCode, onSelect: () => open('activate', w) });
    if (w.state === 'ACTIVE') {
      items.push({
        label: 'Đăng xuất điện thoại',
        icon: Smartphone,
        onSelect: () => open('signout', w),
      });
      items.push({ label: 'Tạm khoá', icon: Lock, onSelect: () => open('suspend', w) });
    }
    if (w.state === 'SUSPENDED')
      items.push({ label: 'Mở khoá', icon: LockOpen, onSelect: () => open('restore', w) });
    if (w.state === 'LEFT')
      items.push({
        label: 'Nhận lại làm việc',
        icon: RotateCcw,
        onSelect: () => open('rehire', w),
      });
    else
      items.push({
        label: 'Cho nghỉ việc',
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
        node = <WorkerFormDialog worker={w} onClose={close} />;
        break;
      case 'activate':
        node = <ActivationDialog worker={w} onClose={close} />;
        break;
      case 'offboard':
        node = <OffboardDialog worker={w} onClose={close} onDone={onOffboarded} />;
        break;
      case 'suspend':
        node = (
          <ConfirmDialog
            title={`Tạm khoá ${name}?`}
            body="Nhân viên không vào được dữ liệu trang trại cho tới khi mở khoá. Mọi bản ghi vẫn được giữ."
            confirm="Tạm khoá"
            icon={Lock}
            danger
            onConfirm={() => setActive.mutateAsync({ id: w.id, active: false, version: w.version })}
            onClose={close}
          />
        );
        break;
      case 'restore':
        node = (
          <ConfirmDialog
            title={`Mở khoá ${name}?`}
            body="Nhân viên đăng nhập và làm việc lại như trước."
            confirm="Mở khoá"
            icon={LockOpen}
            onConfirm={() => setActive.mutateAsync({ id: w.id, active: true, version: w.version })}
            onClose={close}
          />
        );
        break;
      case 'rehire':
        node = (
          <ConfirmDialog
            title={`Nhận lại ${name}?`}
            body={
              w.invitationPending
                ? 'Nhân viên chưa từng đặt mật khẩu: tạo mã kích hoạt mới sau khi nhận lại.'
                : 'Nhân viên đăng nhập lại bằng mật khẩu cũ. Giao chuồng trong phần Sửa thông tin.'
            }
            confirm="Nhận lại làm việc"
            icon={RotateCcw}
            onConfirm={() => rehire.mutateAsync({ id: w.id, version: w.version })}
            onClose={close}
          />
        );
        break;
      case 'signout':
        node = (
          <ConfirmDialog
            title="Đăng xuất khỏi điện thoại?"
            body={`${name} cần đăng nhập lại bằng mật khẩu. Dùng khi mất máy hoặc đổi máy.`}
            confirm="Đăng xuất"
            icon={Smartphone}
            danger
            onConfirm={() => signOut.mutateAsync(w.id)}
            onClose={close}
          />
        );
        break;
    }
  }

  return { open, menu, node };
};
