import { useLingui } from '@lingui/react/macro';
import React, { useState } from 'react';
import { Check, ExternalLink, FileText, Pencil, X } from 'lucide-react';
import { openProtectedAttachment } from '@/api/tenant/lotPaperUpload';
import type { LotDocument } from '@/api/tenant/taskAcceptance';
import { PhotoViewer, type PileShot } from '@/components/domain/PhotoPile';
import { ShotImage } from '@/components/domain/ShotParts';
import { useFarmSession } from '@/hooks/useFarmSession';
import { useRenameLotDocument } from '@/hooks/queries/tenant/useLotDocuments';
import { PAPER_ICON, usePaperKind } from './paperKinds';

/**
 * Purchase papers (tủ hồ sơ của lô), one row each: its first page as a sheet of A4 (more pages stacked behind it, how
 * many on it) opening every page, its name, its kind, who kept it. With renaming on (the owner's lot cabinet) a pencil
 * renames it in place.
 */
export const PaperList: React.FC<{ papers: LotDocument[]; renaming?: boolean }> = ({
  papers,
  renaming = false,
}) => (
  <ul className="m-0 flex list-none flex-col p-0">
    {papers.map((p, i) => (
      <PaperRow key={p.id} paper={p} first={i === 0} renaming={renaming} />
    ))}
  </ul>
);

const PaperRow: React.FC<{ paper: LotDocument; first: boolean; renaming: boolean }> = ({
  paper,
  first,
  renaming,
}) => {
  const { t } = useLingui();
  const farmId = useFarmSession().currentFarmId ?? '';
  const kindOf = usePaperKind();
  const rename = useRenameLotDocument();
  const [editing, setEditing] = useState<string | null>(null);
  const [seen, setSeen] = useState(false);
  const Icon = PAPER_ICON[paper.kind];
  const pdfPages = paper.pages.filter((g) => g.mediaType === 'application/pdf');
  const imagePages = paper.pages.filter((g) => g.mediaType !== 'application/pdf');
  const shots: PileShot[] = imagePages.map((g) => ({
    key: g.attachmentId,
    kind: 'proof',
    downloadPath: g.downloadPath,
  }));
  const firstIsPdf = paper.pages[0]?.mediaType === 'application/pdf';
  const pages = paper.pages.length;
  const name = paper.name;
  const kind = kindOf(paper.kind);
  const by = paper.createdBy;
  const openPaper = () => {
    if (imagePages.length > 0 && !firstIsPdf) {
      setSeen(true);
      return;
    }
    const first = paper.pages[0];
    if (first && farmId) void openProtectedAttachment(farmId, first.downloadPath);
  };
  const save = () => {
    const next = editing?.trim();
    if (!next || next === name) return setEditing(null);
    rename.mutate({ id: paper.id, name: next }, { onSuccess: () => setEditing(null) });
  };
  return (
    <li
      className={`flex items-center gap-3.5 px-4 py-3 ${first ? '' : 'shadow-[inset_0_1px_0_var(--color-line)]'}`}
    >
      {/* The first page as a sheet of paper, the others stacked behind it. */}
      <button
        type="button"
        onClick={openPaper}
        aria-label={t`Xem ${pages} trang của ${name}`}
        className="group relative h-[58px] w-[42px] shrink-0 cursor-zoom-in border-0 bg-transparent p-0 focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-focus"
      >
        {pages > 1 && (
          <span
            aria-hidden
            className="absolute inset-0 translate-x-[3px] -translate-y-[3px] rounded-[4px] bg-surface shadow-[0_0_0_1px_var(--color-line)]"
          />
        )}
        <span className="absolute inset-0 flex items-center justify-center overflow-hidden rounded-[4px] bg-white shadow-[0_0_0_1px_var(--color-line),0_2px_6px_rgba(15,23,42,0.12)] transition-transform group-hover:-translate-y-0.5">
          {firstIsPdf ? (
            <FileText className="h-5 w-5 text-danger" aria-hidden />
          ) : (
            shots[0] && <ShotImage shot={shots[0]} edge={160} />
          )}
        </span>
        <span className="absolute -bottom-1.5 -right-1.5 inline-flex h-[18px] min-w-[18px] items-center justify-center rounded-full bg-ink px-1 text-[10.5px] font-bold text-white tabular-nums">
          {pages}
        </span>
      </button>
      <span className="flex min-w-0 flex-1 flex-col gap-1">
        {editing != null ? (
          <span className="flex items-center gap-1.5">
            <input
              autoFocus
              value={editing}
              maxLength={120}
              aria-label={t`Tên tài liệu`}
              placeholder={t`Nhập tên tài liệu`}
              onChange={(e) => setEditing(e.target.value)}
              onKeyDown={(e) => {
                if (e.key === 'Enter') save();
                if (e.key === 'Escape') setEditing(null);
              }}
              className="h-8 min-w-0 flex-1 rounded-[8px] border-0 bg-surface-sunken px-2.5 text-[14.5px] text-ink outline-none focus:shadow-[0_0_0_1.5px_var(--color-brand)]"
            />
            <button
              type="button"
              aria-label={t`Lưu tên`}
              disabled={rename.isPending}
              onClick={save}
              className="inline-flex h-8 w-8 cursor-pointer items-center justify-center rounded-[8px] border-0 bg-brand text-white"
            >
              <Check className="h-4 w-4" aria-hidden />
            </button>
            <button
              type="button"
              aria-label={t`Huỷ`}
              onClick={() => setEditing(null)}
              className="inline-flex h-8 w-8 cursor-pointer items-center justify-center rounded-[8px] border-0 bg-surface-sunken text-ink-muted"
            >
              <X className="h-4 w-4" aria-hidden />
            </button>
          </span>
        ) : (
          <span className="truncate text-[15px] font-semibold text-ink">{name}</span>
        )}
        <span className="flex min-w-0 items-center gap-1.5 text-[13px] text-ink-muted">
          <Icon className="h-3.5 w-3.5 shrink-0" aria-hidden />
          <span className="truncate">
            {kind} · {by}
          </span>
        </span>
        {pdfPages.length > 0 && (
          <span className="flex flex-wrap gap-1.5 pt-0.5">
            {pdfPages.map((pg) => (
              <button
                key={pg.attachmentId}
                type="button"
                onClick={() => farmId && void openProtectedAttachment(farmId, pg.downloadPath)}
                className="inline-flex cursor-pointer items-center gap-1 rounded-md border border-line bg-surface-sunken px-2 py-0.5 text-[11.5px] font-semibold text-ink hover:bg-surface"
              >
                <FileText className="h-3 w-3 text-danger" aria-hidden />
                <span className="max-w-[160px] truncate">{pg.fileName || 'PDF'}</span>
                <ExternalLink className="h-3 w-3 text-ink-muted" aria-hidden />
              </button>
            ))}
          </span>
        )}
      </span>
      {renaming && editing == null && (
        <button
          type="button"
          aria-label={t`Đổi tên ${name}`}
          onClick={() => setEditing(name)}
          className="inline-flex h-8 w-8 shrink-0 cursor-pointer items-center justify-center rounded-[8px] border-0 bg-transparent text-ink-muted hover:bg-surface-sunken hover:text-ink"
        >
          <Pencil className="h-4 w-4" aria-hidden />
        </button>
      )}
      {seen && (
        <PhotoViewer
          shots={shots}
          start={0}
          all={false}
          title={t`${name} · ${pages} trang`}
          onClose={() => setSeen(false)}
        />
      )}
    </li>
  );
};
