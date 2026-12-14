import { Trans, useLingui } from '@lingui/react/macro';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { Fingerprint, KeyRound, Trash2 } from 'lucide-react';
import { ApiError } from '@/api/http';
import {
  deletePasskey,
  listPasskeys,
  passkeyCancelled,
  passkeysSupported,
  registerPasskey,
  type Passkey,
} from '@/api/passkeyApi';
import { Button } from '@/components/ui/Button';
import { ConfirmDialog } from '@/components/ui/ConfirmDialog';
import { Dialog } from '@/components/ui/Dialog';
import { IconButton } from '@/components/ui/IconButton';
import { TextField } from '@/components/ui/TextField';

const KEY = ['account', 'passkeys'] as const;

/** A name for the key from the browser, so the list tells the owner's devices apart. */
const deviceName = () => {
  const ua = navigator.userAgent;
  const os = /iPhone|iPad/.test(ua)
    ? 'iPhone'
    : /Android/.test(ua)
      ? 'Android'
      : /Mac/.test(ua)
        ? 'Mac'
        : /Windows/.test(ua)
          ? 'Windows'
          : 'PC';
  const browser = /Edg\//.test(ua)
    ? 'Edge'
    : /Chrome\//.test(ua)
      ? 'Chrome'
      : /Safari\//.test(ua)
        ? 'Safari'
        : /Firefox\//.test(ua)
          ? 'Firefox'
          : '';
  return [os, browser].filter(Boolean).join(' · ');
};

/**
 * The signed-in account's Passkeys (owner portal and Super Admin console): the ones saved on the account, and adding one on this device. Adding asks for the password
 * again (the server wants a recent check), then the browser's own Passkey prompt (Touch ID, Windows Hello, phone).
 */
export const PasskeyDialog = ({
  onClose,
  onChanged,
}: {
  onClose: () => void;
  /** Runs after a key is added or removed, e.g. to reload the signed-in user. */
  onChanged?: () => Promise<unknown> | void;
}) => {
  const { t, i18n } = useLingui();
  const client = useQueryClient();
  const keys = useQuery({ queryKey: KEY, queryFn: listPasskeys });
  const [name, setName] = useState(deviceName);
  const [password, setPassword] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [added, setAdded] = useState(false);
  const [removing, setRemoving] = useState<Passkey | null>(null);

  const add = useMutation({
    mutationFn: () => registerPasskey(password, name.trim() || deviceName()),
    onSuccess: async () => {
      setPassword('');
      setAdded(true);
      await Promise.all([client.invalidateQueries({ queryKey: KEY }), onChanged?.()]);
    },
    onError: (err) => {
      if (passkeyCancelled(err)) return;
      setError(
        err instanceof ApiError && (err.status === 401 || err.code === 'INVALID_CREDENTIALS')
          ? t`Mật khẩu không đúng.`
          : err instanceof ApiError && err.status === 429
            ? t`Bạn thử quá nhiều lần. Đợi một phút rồi thử lại.`
            : err instanceof DOMException && err.name === 'InvalidStateError'
              ? t`Máy này đã có Passkey của tài khoản.`
              : t`Không thêm được Passkey. Thử lại sau.`,
      );
    },
  });
  const remove = useMutation({
    mutationFn: (id: string) => deletePasskey(id),
    onSuccess: async () => {
      await Promise.all([client.invalidateQueries({ queryKey: KEY }), onChanged?.()]);
    },
  });

  const list = keys.data ?? [];
  const removingName = removing?.credentialName || 'Passkey';
  const supported = passkeysSupported();

  return (
    <>
      <Dialog
        title={t`Passkey`}
        description={t`Đăng nhập bằng vân tay, khuôn mặt hoặc mã máy thay cho mật khẩu.`}
        onClose={onClose}
        width="480px"
        as="form"
        onSubmit={(e) => {
          e.preventDefault();
          setError(null);
          setAdded(false);
          add.mutate();
        }}
        footer={
          <>
            {error ? (
              <p role="alert" className="m-0 text-sm font-semibold text-danger">
                {error}
              </p>
            ) : added ? (
              <p role="status" className="m-0 text-sm font-semibold text-[#00875a]">
                <Trans>Đã thêm Passkey.</Trans>
              </p>
            ) : null}
            <span className="flex-1" />
            <Button
              type="submit"
              variant="brand"
              size="compact"
              disabled={!supported || !password || add.isPending}
              icon={<Fingerprint className="h-[18px] w-[18px]" aria-hidden />}
            >
              {add.isPending ? t`Đang thêm…` : t`Thêm Passkey`}
            </Button>
          </>
        }
      >
        <div className="flex flex-col gap-5">
          <section aria-label={t`Passkey đã lưu`} className="flex flex-col">
            {keys.isLoading ? (
              <p className="m-0 text-sm text-ink-muted">
                <Trans>Đang tải…</Trans>
              </p>
            ) : list.length === 0 ? (
              <p className="m-0 text-sm text-ink-muted">
                <Trans>Chưa có Passkey nào.</Trans>
              </p>
            ) : (
              <ul className="m-0 flex list-none flex-col p-0">
                {list.map((k) => {
                  const keyName = k.credentialName || 'Passkey';
                  return (
                    <li
                      key={k.id}
                      className="flex items-center gap-3 border-b border-line py-2.5 last:border-b-0"
                    >
                      <span className="flex h-9 w-9 shrink-0 items-center justify-center rounded-lg bg-[#00875a]/10 text-[#00875a]">
                        <KeyRound className="h-[18px] w-[18px]" aria-hidden />
                      </span>
                      <span className="flex min-w-0 flex-1 flex-col">
                        <span className="truncate text-[14px] font-semibold">
                          {k.credentialName || t`Passkey`}
                        </span>
                        <span className="text-[12.5px] text-ink-muted">
                          {i18n.date(k.createdAt, { dateStyle: 'medium' })}
                        </span>
                      </span>
                      <IconButton label={t`Xoá ${keyName}`} onClick={() => setRemoving(k)}>
                        <Trash2 className="h-4 w-4" aria-hidden />
                      </IconButton>
                    </li>
                  );
                })}
              </ul>
            )}
          </section>
          {supported ? (
            <div className="flex flex-col gap-3 border-t border-line pt-4">
              <TextField
                id="passkey-name"
                label={t`Tên Passkey`}
                placeholder={t`Nhập tên passkey`}
                value={name}
                maxLength={60}
                onChange={(e) => setName(e.target.value)}
              />
              <TextField
                id="passkey-password"
                label={t`Mật khẩu hiện tại`}
                placeholder={t`Nhập mật khẩu hiện tại`}
                type="password"
                autoComplete="current-password"
                value={password}
                onChange={(e) => setPassword(e.target.value)}
              />
            </div>
          ) : (
            <p className="m-0 text-sm text-ink-muted">
              <Trans>Trình duyệt này không dùng được Passkey.</Trans>
            </p>
          )}
        </div>
      </Dialog>
      {removing && (
        <ConfirmDialog
          title={t`Xoá Passkey`}
          body={t`Thiết bị "${removingName}" sẽ không đăng nhập bằng Passkey được nữa.`}
          confirm={t`Xoá`}
          icon={Trash2}
          danger
          onConfirm={() => remove.mutate(removing.id)}
          onClose={() => setRemoving(null)}
        />
      )}
    </>
  );
};
