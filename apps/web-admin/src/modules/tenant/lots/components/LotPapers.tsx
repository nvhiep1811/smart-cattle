import { useLingui } from '@lingui/react/macro';
import React, { useMemo, useRef, useState } from 'react';
import { FolderOpen, Loader2, Plus, Truck } from 'lucide-react';
import { createLotDocumentDraft, uploadLotPaperFile } from '@/api/tenant/lotPaperUpload';
import type { LotDocument } from '@/api/tenant/taskAcceptance';
import { PaperList } from '@/components/domain/PaperList';
import {
  PAPER_ICON,
  PAPER_KINDS,
  paperDay,
  usePaperKind,
  type PaperKind,
} from '@/components/domain/paperKinds';
import { glassIconButtonClass } from '@/components/ui/classes';
import { PanelDrawer } from '@/components/ui/PanelDrawer';
import { Tooltip } from '@/components/ui/Tooltip';
import { useFarmSession } from '@/hooks/useFarmSession';
import { useCreateLotDocument, useLotDocuments } from '@/hooks/queries/tenant/useLotDocuments';
import { CarePanelHeader } from './CareDayPanel';

/** The lot's papers grouped by intake (task or self-intake order) or direct cabinet additions, earliest first. */
const byIntake = (papers: LotDocument[]) => {
  const groups = new Map<string, { key: string; fromIntake: boolean; docs: LotDocument[] }>();
  for (const p of papers) {
    const key = p.intakeTaskId ?? p.intakeOrderId ?? 'direct';
    const fromIntake = !!(p.intakeTaskId || p.intakeOrderId);
    const cur = groups.get(key);
    if (cur) cur.docs.push(p);
    else groups.set(key, { key, fromIntake, docs: [p] });
  }
  return [...groups.values()]
    .map((g) => ({ ...g, at: g.docs.map((d) => d.createdAt).sort()[0] }))
    .sort((a, b) => a.at.localeCompare(b.at));
};

/**
 * Hồ sơ of a lot (owner): on the lot card's head, a folder with how many papers the lot keeps. It opens the cabinet:
 * four drawers (hoá đơn, hợp đồng, kiểm dịch, khác) with how many papers each holds, one opening only its own; under
 * them the papers by the intake they came with, each opening its pages, renamed in place.
 */
export const LotPapers: React.FC<{ lotId: string; lotName: string }> = ({ lotId, lotName }) => {
  const { t } = useLingui();
  const papers = useLotDocuments(lotId);
  const [open, setOpen] = useState(false);
  const list = useMemo(() => papers.data ?? [], [papers.data]);
  const count = list.length;
  const pages = list.reduce((n, p) => n + p.pages.length, 0);
  return (
    <>
      <Tooltip label={t`Hồ sơ lô`}>
        <button
          type="button"
          aria-label={t`Hồ sơ của ${lotName}, ${count} tài liệu`}
          onClick={() => setOpen(true)}
          className={`${glassIconButtonClass} relative`}
        >
          <FolderOpen className="h-[18px] w-[18px]" aria-hidden />
          {count > 0 && (
            <span className="absolute -right-1 -top-1 inline-flex h-[18px] min-w-[18px] items-center justify-center rounded-full bg-white px-1 text-[11px] font-bold text-brand-ink tabular-nums">
              {count}
            </span>
          )}
        </button>
      </Tooltip>
      {open && (
        <PanelDrawer label={t`Hồ sơ của ${lotName}`} onClose={() => setOpen(false)} width={480}>
          <CarePanelHeader
            tile={<FolderOpen className="h-[22px] w-[22px]" aria-hidden />}
            title={lotName}
            sub={count ? t`Hồ sơ lô · ${count} tài liệu · ${pages} trang` : t`Hồ sơ lô`}
            onClose={() => setOpen(false)}
          />
          <Cabinet lotId={lotId} papers={list} loading={papers.isLoading} />
        </PanelDrawer>
      )}
    </>
  );
};

const Cabinet: React.FC<{ lotId: string; papers: LotDocument[]; loading: boolean }> = ({
  lotId,
  papers,
  loading,
}) => {
  const { t } = useLingui();
  const farmId = useFarmSession().currentFarmId ?? '';
  const kindOf = usePaperKind();
  const createDoc = useCreateLotDocument();
  const fileRef = useRef<HTMLInputElement>(null);
  const [drawer, setDrawer] = useState<PaperKind | null>(null);
  const [uploading, setUploading] = useState(false);
  const [uploadError, setUploadError] = useState<string | null>(null);
  const shown = drawer ? papers.filter((p) => p.kind === drawer) : papers;
  const groups = byIntake(shown);
  const held = (k: PaperKind) => papers.filter((p) => p.kind === k).length;

  const handleAddFiles = async (list: FileList | null) => {
    if (!list || list.length === 0 || !farmId) return;
    const files = Array.from(list).slice(0, 20);
    if (fileRef.current) fileRef.current.value = '';
    setUploading(true);
    setUploadError(null);
    try {
      const draft = await createLotDocumentDraft(farmId);
      const uploadedIds: string[] = [];
      for (const f of files) {
        const meta = await uploadLotPaperFile(farmId, draft.id, f);
        uploadedIds.push(meta.id);
      }
      const fileCount = files.length;
      const firstName = files[0].name.replace(/\.[^.]+$/, '').slice(0, 120) || t`Giấy tờ lô`;
      const docName = fileCount === 1 ? firstName : t`Giấy tờ lô (${fileCount} file)`;
      await createDoc.mutateAsync({
        lotId,
        body: {
          draftId: draft.id,
          name: docName,
          kind: drawer ?? 'INVOICE',
          attachmentIds: uploadedIds,
        },
      });
    } catch {
      setUploadError(t`Chưa tải lên được file. Chỉ hỗ trợ ảnh JPG, PNG hoặc PDF.`);
    } finally {
      setUploading(false);
    }
  };

  return (
    <div className="flex min-h-0 flex-1 flex-col gap-4 overflow-y-auto p-4 [scrollbar-width:none] [&::-webkit-scrollbar]:hidden">
      {/* The cabinet's four drawers: what each holds; one opens only its own papers. */}
      <div role="group" aria-label={t`Loại chứng từ`} className="grid grid-cols-4 gap-2">
        {PAPER_KINDS.map((k) => {
          const Icon = PAPER_ICON[k];
          const n = held(k);
          const on = drawer === k;
          return (
            <button
              key={k}
              type="button"
              aria-pressed={on}
              disabled={n === 0}
              onClick={() => setDrawer(on ? null : k)}
              className={`flex cursor-pointer flex-col items-start gap-2 rounded-[12px] border-0 p-3 text-left transition-colors disabled:cursor-default ${
                on
                  ? 'bg-brand text-white'
                  : 'bg-surface text-ink shadow-[0_0_0_1px_var(--color-line)] hover:bg-surface-sunken disabled:hover:bg-surface'
              }`}
            >
              <Icon
                className={`h-[18px] w-[18px] ${on ? 'text-white' : n ? 'text-brand-ink' : 'text-ink-placeholder'}`}
                aria-hidden
              />
              <span className="flex flex-col">
                <strong
                  className={`text-[20px] leading-6 tabular-nums ${on ? '' : n ? 'text-ink' : 'text-ink-placeholder'}`}
                >
                  {n}
                </strong>
                <span className={`text-[12.5px] ${on ? 'text-white/85' : 'text-ink-muted'}`}>
                  {kindOf(k)}
                </span>
              </span>
            </button>
          );
        })}
      </div>

      {/* Owner "+ Thêm file" button for adding purchase/sale papers (JPG/PNG/PDF) directly to the lot */}
      <div className="flex flex-col gap-1.5">
        <input
          ref={fileRef}
          type="file"
          multiple
          accept="image/jpeg,image/png,application/pdf"
          className="sr-only"
          onChange={(e) => void handleAddFiles(e.target.files)}
        />
        <button
          type="button"
          disabled={uploading}
          onClick={() => fileRef.current?.click()}
          className="inline-flex h-9 w-full cursor-pointer items-center justify-center gap-1.5 rounded-[10px] border border-dashed border-line-strong bg-surface text-[13.5px] font-semibold text-brand-ink hover:bg-surface-sunken disabled:cursor-not-allowed disabled:opacity-50"
        >
          {uploading ? (
            <Loader2 className="h-4 w-4 animate-spin" aria-hidden />
          ) : (
            <Plus className="h-4 w-4" aria-hidden />
          )}
          {uploading ? t`Đang tải file…` : t`Thêm file`}
        </button>
        {uploadError && (
          <p role="alert" className="m-0 text-[12.5px] font-medium text-danger">
            {uploadError}
          </p>
        )}
      </div>

      {loading ? (
        <p className="m-2 text-[13px] text-ink-muted">{t`Đang tải…`}</p>
      ) : papers.length === 0 ? (
        <div className="flex flex-col items-center gap-3 rounded-[12px] bg-surface px-6 py-10 text-center shadow-[0_0_0_1px_var(--color-line)]">
          <span className="inline-flex h-14 w-14 items-center justify-center rounded-[16px] bg-brand-soft text-brand-ink">
            <FolderOpen className="h-7 w-7" aria-hidden />
          </span>
          <strong className="text-[16px] text-ink">{t`Tủ hồ sơ còn trống`}</strong>
          <span className="max-w-[300px] text-[13.5px] leading-5 text-ink-muted">
            {t`Hoá đơn, hợp đồng, giấy kiểm dịch nhân viên chụp lúc nhập bò sẽ vào đây khi bạn duyệt phiếu nhập.`}
          </span>
        </div>
      ) : (
        groups.map((g) => {
          const day = paperDay(g.at);
          const n = g.docs.length;
          return (
            <section key={g.key} className="flex flex-col gap-1.5">
              <div className="flex items-center justify-between px-1 text-[13px] font-semibold text-ink-muted">
                <span className="inline-flex items-center gap-1.5">
                  <Truck className="h-3.5 w-3.5" aria-hidden />
                  {g.fromIntake ? t`Nhập bò · ${day}` : t`Chủ trại thêm · ${day}`}
                </span>
                <span className="font-normal tabular-nums">{t`${n} tài liệu`}</span>
              </div>
              <div className="overflow-hidden rounded-[12px] bg-surface shadow-[0_0_0_1px_var(--color-line)]">
                <PaperList papers={g.docs} renaming />
              </div>
            </section>
          );
        })
      )}
    </div>
  );
};
