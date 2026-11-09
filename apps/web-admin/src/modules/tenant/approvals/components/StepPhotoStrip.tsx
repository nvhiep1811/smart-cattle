import { useLingui } from '@lingui/react/macro';
import React, { useEffect, useState } from 'react';
import { ImageOff, Loader2, X } from 'lucide-react';
import type { StepPhotos } from '@/api/tenant/taskAcceptance';
import { usePhotoUrl } from '@/hooks/queries/tenant/useTaskReviews';

type File = StepPhotos['files'][number];

const Thumb: React.FC<{ file: File; onOpen: (url: string) => void }> = ({ file, onOpen }) => {
  const { t } = useLingui();
  const { url, loading } = usePhotoUrl(file.downloadPath);
  return (
    <button
      type="button"
      aria-label={t`Xem ảnh ${file.fileName}`}
      disabled={!url}
      onClick={() => url && onOpen(url)}
      className="relative inline-flex h-[72px] w-24 shrink-0 cursor-zoom-in items-center justify-center overflow-hidden rounded-lg bg-surface-sunken disabled:cursor-default focus-visible:outline-2 focus-visible:outline-focus"
    >
      {url ? (
        <img src={url} alt="" className="h-full w-full object-cover" />
      ) : loading ? (
        <Loader2 className="h-4 w-4 animate-spin text-ink-muted" aria-hidden />
      ) : (
        <ImageOff className="h-4 w-4 text-ink-muted" aria-hidden />
      )}
    </button>
  );
};

/** The photos a worker took for one step, opened large on click. */
export const StepPhotoStrip: React.FC<{ files: File[] }> = ({ files }) => {
  const { t } = useLingui();
  const [open, setOpen] = useState<string | null>(null);
  useEffect(() => {
    if (!open) return;
    const close = (e: KeyboardEvent) => e.key === 'Escape' && setOpen(null);
    window.addEventListener('keydown', close);
    return () => window.removeEventListener('keydown', close);
  }, [open]);
  if (!files.length) return null;
  return (
    <>
      <div className="flex flex-wrap gap-2 px-4 pb-3 pl-[60px]">
        {files.map((f) => (
          <Thumb key={f.id} file={f} onOpen={setOpen} />
        ))}
      </div>
      {open && (
        <div
          role="dialog"
          aria-modal="true"
          aria-label={t`Ảnh minh chứng`}
          onClick={() => setOpen(null)}
          className="fixed inset-0 z-[80] flex items-center justify-center bg-black/80 p-6"
        >
          <img
            src={open}
            alt=""
            className="max-h-full max-w-full rounded-xl object-contain"
            onClick={(e) => e.stopPropagation()}
          />
          <button
            type="button"
            aria-label={t`Đóng`}
            onClick={() => setOpen(null)}
            className="absolute right-5 top-5 inline-flex h-10 w-10 cursor-pointer items-center justify-center rounded-full bg-white/15 text-white hover:bg-white/25 focus-visible:outline-2 focus-visible:outline-white"
          >
            <X className="h-5 w-5" aria-hidden />
          </button>
        </div>
      )}
    </>
  );
};
