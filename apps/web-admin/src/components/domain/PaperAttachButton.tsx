import { useLingui } from '@lingui/react/macro';
import React, { useEffect, useRef, useState } from 'react';
import { FileText, Image as ImageIcon, Loader2, Paperclip, Plus, Trash2 } from 'lucide-react';
import {
  cancelDraftAttachment,
  createLotDocumentDraft,
  resolvePaperMediaType,
  uploadLotPaperFile,
} from '@/api/tenant/lotPaperUpload';
import { ApiError } from '@/api/http';
import { Tooltip } from '@/components/ui/Tooltip';
import { useFarmSession } from '@/hooks/useFarmSession';

export interface AttachedPaperFile {
  localId: string;
  attachmentId: string | null;
  fileName: string;
  mediaType: string;
  previewUrl: string | null;
  status: 'uploading' | 'ready' | 'error';
  error?: string;
}

export interface PaperAttachValue {
  draftId: string | null;
  files: AttachedPaperFile[];
}

export interface PaperAttachButtonProps {
  /** Tooltip & popover heading, e.g. "Giấy mua bò" or "Giấy bán bò". */
  label: string;
  value: PaperAttachValue;
  onChange: React.Dispatch<React.SetStateAction<PaperAttachValue>>;
  disabled?: boolean;
  /** Styling variant matching header green bar ('header') or neutral surface ('surface'). */
  tone?: 'header' | 'surface';
}

const MAX_FILES = 20;

/**
 * Paperclip icon button with count badge + clean popover listing attached purchase/sale files (images or PDF)
 * and a "+ Thêm file" trigger. Uploads immediately to a LOT_DOCUMENT_CREATE draft; never reads/OCRs files.
 */
export const PaperAttachButton: React.FC<PaperAttachButtonProps> = ({
  label,
  value,
  onChange,
  disabled = false,
  tone = 'header',
}) => {
  const { t } = useLingui();
  const farmId = useFarmSession().currentFarmId ?? '';
  const [open, setOpen] = useState(false);
  const rootRef = useRef<HTMLDivElement>(null);
  const fileInputRef = useRef<HTMLInputElement>(null);
  const draftPromiseRef = useRef<Promise<string> | null>(null);
  const draftIdRef = useRef<string | null>(value.draftId);
  const previewUrlsRef = useRef<string[]>([]);

  useEffect(() => {
    draftIdRef.current = value.draftId;
    if (!value.draftId) draftPromiseRef.current = null;
  }, [value.draftId]);

  useEffect(
    () => () => {
      for (const u of previewUrlsRef.current) URL.revokeObjectURL(u);
    },
    [],
  );

  useEffect(() => {
    if (!open) return;
    const onPointerDown = (e: MouseEvent) => {
      if (rootRef.current && !rootRef.current.contains(e.target as Node)) setOpen(false);
    };
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.key === 'Escape') setOpen(false);
    };
    document.addEventListener('mousedown', onPointerDown);
    document.addEventListener('keydown', onKeyDown);
    return () => {
      document.removeEventListener('mousedown', onPointerDown);
      document.removeEventListener('keydown', onKeyDown);
    };
  }, [open]);

  const ensureDraft = async (): Promise<string> => {
    if (draftIdRef.current) return draftIdRef.current;
    if (!draftPromiseRef.current) {
      draftPromiseRef.current = createLotDocumentDraft(farmId).then((d) => {
        draftIdRef.current = d.id;
        onChange((prev) => ({ ...prev, draftId: d.id }));
        return d.id;
      });
    }
    try {
      return await draftPromiseRef.current;
    } catch (err) {
      draftPromiseRef.current = null;
      throw err;
    }
  };

  const handleFilesSelected = async (list: FileList | null) => {
    if (!list || list.length === 0 || !farmId) return;
    const remaining = Math.max(0, MAX_FILES - value.files.length);
    const picked = Array.from(list).slice(0, remaining);
    if (fileInputRef.current) fileInputRef.current.value = '';
    if (picked.length === 0) return;

    for (const file of picked) {
      const localId = crypto.randomUUID();
      const mediaType = resolvePaperMediaType(file);
      const previewUrl = URL.createObjectURL(file);
      previewUrlsRef.current.push(previewUrl);

      if (!mediaType) {
        onChange((prev) => ({
          ...prev,
          files: [
            ...prev.files,
            {
              localId,
              attachmentId: null,
              fileName: file.name,
              mediaType: file.type || 'application/octet-stream',
              previewUrl,
              status: 'error',
              error: t`Chỉ hỗ trợ ảnh JPG, PNG hoặc file PDF`,
            },
          ],
        }));
        continue;
      }

      onChange((prev) => ({
        ...prev,
        files: [
          ...prev.files,
          {
            localId,
            attachmentId: null,
            fileName: file.name,
            mediaType,
            previewUrl,
            status: 'uploading',
          },
        ],
      }));

      void (async () => {
        try {
          const draftId = await ensureDraft();
          const uploaded = await uploadLotPaperFile(farmId, draftId, file);
          onChange((prev) => ({
            ...prev,
            draftId,
            files: prev.files.map((item) =>
              item.localId === localId
                ? { ...item, attachmentId: uploaded.id, status: 'ready', error: undefined }
                : item,
            ),
          }));
        } catch (err) {
          const message =
            err instanceof ApiError
              ? err.serverMessage === 'FILE_TOO_LARGE'
                ? t`Dung lượng file vượt mức cho phép`
                : err.serverMessage === 'UNSUPPORTED_MEDIA_TYPE'
                  ? t`Chỉ hỗ trợ ảnh JPG, PNG hoặc file PDF`
                  : err.serverMessage === 'ATTACHMENT_REJECTED'
                    ? t`File không hợp lệ hoặc không qua kiểm tra`
                    : err.serverMessage === 'ATTACHMENT_TIMEOUT'
                      ? t`Kiểm tra file quá lâu, thử tải lại`
                      : err.message
              : t`Chưa tải lên được. Thử lại.`;
          onChange((prev) => ({
            ...prev,
            files: prev.files.map((item) =>
              item.localId === localId ? { ...item, status: 'error', error: message } : item,
            ),
          }));
        }
      })();
    }
  };

  const handleRemove = (item: AttachedPaperFile) => {
    if (item.attachmentId && farmId) {
      void cancelDraftAttachment(farmId, item.attachmentId);
    }
    onChange((prev) => ({
      ...prev,
      files: prev.files.filter((f) => f.localId !== item.localId),
    }));
  };

  const readyCount = value.files.filter((f) => f.status === 'ready').length;
  const uploadingCount = value.files.filter((f) => f.status === 'uploading').length;
  const badgeCount = value.files.length;

  const buttonClass =
    tone === 'header'
      ? 'relative inline-flex h-9 w-9 shrink-0 cursor-pointer items-center justify-center rounded-full border-0 bg-white/15 text-white hover:bg-white/25 focus-visible:outline-2 focus-visible:outline-white disabled:cursor-not-allowed disabled:opacity-50'
      : 'relative inline-flex h-8 w-8 shrink-0 cursor-pointer items-center justify-center rounded-lg border border-line-strong bg-surface text-ink hover:bg-surface-sunken focus-visible:outline-2 focus-visible:outline-focus disabled:cursor-not-allowed disabled:opacity-50';

  return (
    <div ref={rootRef} className="relative">
      <Tooltip label={label}>
        <button
          type="button"
          aria-label={label}
          aria-expanded={open}
          disabled={disabled}
          onClick={() => setOpen((prev) => !prev)}
          className={buttonClass}
        >
          {uploadingCount > 0 ? (
            <Loader2 className="h-[18px] w-[18px] animate-spin" aria-hidden />
          ) : (
            <Paperclip className="h-[18px] w-[18px]" aria-hidden />
          )}
          {badgeCount > 0 && (
            <span className="absolute -right-1 -top-1 inline-flex h-[18px] min-w-[18px] items-center justify-center rounded-full bg-white px-1 text-[11px] font-bold text-brand-ink tabular-nums shadow-sm">
              {badgeCount}
            </span>
          )}
        </button>
      </Tooltip>

      <input
        ref={fileInputRef}
        type="file"
        multiple
        accept="image/jpeg,image/png,application/pdf"
        className="sr-only"
        onChange={(e) => void handleFilesSelected(e.target.files)}
      />

      {open && (
        <div
          role="dialog"
          aria-label={label}
          className="absolute right-0 top-[calc(100%+8px)] z-50 flex w-[320px] flex-col gap-2.5 rounded-xl border border-line bg-surface p-3 text-ink shadow-xl"
        >
          <div className="flex items-center justify-between gap-2">
            <strong className="text-[13.5px] font-semibold text-ink">{label}</strong>
            <span className="text-[12px] text-ink-muted tabular-nums">
              {t`${readyCount}/${MAX_FILES} file`}
            </span>
          </div>

          {value.files.length === 0 ? (
            <p className="m-0 text-[12.5px] text-ink-muted">
              {t`Chưa gắn file nào. Lưu để đối chiếu (ảnh JPG/PNG hoặc PDF).`}
            </p>
          ) : (
            <ul className="m-0 flex max-h-[220px] list-none flex-col gap-1.5 overflow-y-auto p-0">
              {value.files.map((item) => {
                const isPdf = item.mediaType === 'application/pdf';
                return (
                  <li
                    key={item.localId}
                    className="flex items-center gap-2 rounded-lg bg-surface-sunken px-2.5 py-2"
                  >
                    {isPdf ? (
                      <FileText className="h-4 w-4 shrink-0 text-danger" aria-hidden />
                    ) : (
                      <ImageIcon className="h-4 w-4 shrink-0 text-brand-ink" aria-hidden />
                    )}
                    <div className="flex min-w-0 flex-1 flex-col">
                      {item.previewUrl ? (
                        <a
                          href={item.previewUrl}
                          target="_blank"
                          rel="noopener noreferrer"
                          className="truncate text-[13px] font-semibold text-ink no-underline hover:underline"
                        >
                          {item.fileName}
                        </a>
                      ) : (
                        <span className="truncate text-[13px] font-semibold text-ink">
                          {item.fileName}
                        </span>
                      )}
                      {item.status === 'uploading' && (
                        <span className="inline-flex items-center gap-1 text-[11.5px] text-ink-muted">
                          <Loader2 className="h-3 w-3 animate-spin" aria-hidden />
                          {t`Đang tải lên…`}
                        </span>
                      )}
                      {item.status === 'ready' && (
                        <span className="inline-flex items-center gap-1 text-[11.5px] font-medium text-brand-ink">
                          <span className="h-1.5 w-1.5 rounded-full bg-brand" aria-hidden />
                          {t`Đã sẵn sàng`}
                        </span>
                      )}
                      {item.status === 'error' && (
                        <span className="text-[11.5px] font-medium text-danger">
                          {item.error ?? t`Tải lên thất bại`}
                        </span>
                      )}
                    </div>
                    <Tooltip label={t`Bỏ file`}>
                      {(() => {
                        const fname = item.fileName;
                        return (
                          <button
                            type="button"
                            aria-label={t`Bỏ file ${fname}`}
                            onClick={() => handleRemove(item)}
                            className="inline-flex h-7 w-7 shrink-0 cursor-pointer items-center justify-center rounded-md border-0 bg-transparent text-ink-muted hover:bg-surface hover:text-danger"
                          >
                            <Trash2 className="h-3.5 w-3.5" aria-hidden />
                          </button>
                        );
                      })()}
                    </Tooltip>
                  </li>
                );
              })}
            </ul>
          )}

          <button
            type="button"
            disabled={value.files.length >= MAX_FILES}
            onClick={() => fileInputRef.current?.click()}
            className="inline-flex h-9 w-full cursor-pointer items-center justify-center gap-1.5 rounded-lg border border-dashed border-line-strong bg-surface text-[13px] font-semibold text-brand-ink hover:bg-surface-sunken disabled:cursor-not-allowed disabled:opacity-50"
          >
            <Plus className="h-4 w-4" aria-hidden />
            {t`Thêm file`}
          </button>
        </div>
      )}
    </div>
  );
};
