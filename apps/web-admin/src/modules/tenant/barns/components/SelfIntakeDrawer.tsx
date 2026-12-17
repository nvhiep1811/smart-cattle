import { useLingui } from '@lingui/react/macro';
import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { ArrowRight, Check, CheckCircle2, Truck } from 'lucide-react';
import { ApiError, newIdempotencyKey } from '@/api/http';
import type { BarnSummary } from '@/api/tenant/barns';
import type { SelfIntakeResult } from '@/api/tenant/intake';
import { PaperAttachButton, type PaperAttachValue } from '@/components/domain/PaperAttachButton';
import { Button } from '@/components/ui/Button';
import { ConfirmDialog } from '@/components/ui/ConfirmDialog';
import { PanelDrawer } from '@/components/ui/PanelDrawer';
import { Select } from '@/components/ui/Select';
import { Tooltip } from '@/components/ui/Tooltip';
import { groupedListClass } from '@/components/ui/classes';
import { useBarnHerd, useBarnOverview } from '@/hooks/queries/tenant/useBarns';
import { useCareTemplates } from '@/hooks/queries/tenant/useCareTemplates';
import { useEarTags } from '@/hooks/queries/tenant/useEarTags';
import { useEnterIntake, useRunningLots } from '@/hooks/queries/tenant/useIntake';
import { useRunningLotKeepers } from '@/hooks/queries/tenant/useTaskPlan';
import { useWorkers } from '@/hooks/queries/tenant/useWorkers';
import { CarePanelHeader } from '@/modules/tenant/lots/components/CareDayPanel';
import { freeLotBarns } from '@/modules/tenant/tasks/intakeBarns';
import { BarnShortage } from '../selfIntake/BarnShortage';
import { SelfIntakeTable } from '../selfIntake/SelfIntakeTable';
import {
  MAX_COWS,
  barnPlan,
  fillStock,
  newRow,
  rowCellId,
  rowErrors,
  serverRowError,
  toRequestCows,
  type BarnRoom,
  type CowRow,
  type RowError,
  type RowField,
} from '../selfIntake/rows';
import { applyGridToRows, parseClipboardGrid, parseCsv } from '../selfIntake/spreadsheet';

interface FormIssue {
  id: string;
  label: string;
  targetId: string;
}

const VALID_ROW_FIELDS: ReadonlySet<string> = new Set<RowField>([
  'earTagCode',
  'weightKg',
  'temperature',
  'healthy',
  'isolationBarnId',
]);

/**
 * Owner self-intake drawer opened directly from an eligible empty BarnCard.
 * Enters 1–50 cows from the seller's sheet in one transaction with optional new barn creation.
 */
export const SelfIntakeDrawer: React.FC<{
  barn: BarnSummary;
  onClose: () => void;
  onDone?: (text: string) => void;
}> = ({ barn, onClose, onDone }) => {
  const { t } = useLingui();
  const navigate = useNavigate();
  const enter = useEnterIntake();
  const templatesQuery = useCareTemplates('LOT');
  const freeTagsQuery = useEarTags('FREE');
  const allTagsQuery = useEarTags();
  const overviewQuery = useBarnOverview();
  const herdQuery = useBarnHerd();
  const runningLotsQuery = useRunningLots();
  const workersQuery = useWorkers();
  const keepersQuery = useRunningLotKeepers();

  // Keep one idempotency key for the entire lifetime of this open drawer (safe retry on network drop).
  const idempotencyKeyRef = useRef<string>(newIdempotencyKey());
  const seqRef = useRef(1);
  const nextRowKey = () => `r${++seqRef.current}`;

  const [breed, setBreed] = useState('');
  const [careTemplateId, setCareTemplateId] = useState('');
  const [ageText, setAgeText] = useState('');
  const [sex, setSex] = useState<'MALE' | 'FEMALE'>('MALE');
  const [priceText, setPriceText] = useState('');
  const [source, setSource] = useState('');
  const [keeperIds, setKeeperIds] = useState<string[]>([]);
  const [moreBarnIds, setMoreBarnIds] = useState<string[]>([]);
  const [newBarn, setNewBarn] = useState<{ name: string; capacity: string } | null>(null);
  const [rows, setRows] = useState<CowRow[]>(() => [newRow('r1')]);
  const [papers, setPapers] = useState<PaperAttachValue>({ draftId: null, files: [] });
  const [importNotice, setImportNotice] = useState<string | null>(null);
  const [savedResult, setSavedResult] = useState<SelfIntakeResult | null>(null);
  const [attempted, setAttempted] = useState(false);
  const [confirmDiscard, setConfirmDiscard] = useState(false);

  // Server-returned errors mapped back to cells, barn block, keepers row, or footer.
  const [serverCellErrors, setServerCellErrors] = useState<RowError[]>([]);
  const [serverBarnError, setServerBarnError] = useState<string | null>(null);
  const [serverKeeperError, setServerKeeperError] = useState<string | null>(null);
  const [serverFormError, setServerFormError] = useState<string | null>(null);

  const barnName = barn.name;
  const freeSpaces = Math.max(0, barn.capacity - barn.occupancy);
  const title = t`Nhập bò · ${barnName}`;

  const freeTags = useMemo(
    () => (freeTagsQuery.data?.items ?? []).map((item) => item.code),
    [freeTagsQuery.data],
  );
  const freeTagSet = useMemo(() => new Set(freeTags), [freeTags]);
  const knownTagSet = useMemo(() => {
    const set = new Set<string>();
    for (const item of allTagsQuery.data?.items ?? []) set.add(item.code.toUpperCase());
    for (const cow of herdQuery.data?.cattle ?? []) set.add(cow.code.toUpperCase());
    return set;
  }, [allTagsQuery.data, herdQuery.data]);

  // Pre-fill the initial row's stock tag once FREE tags arrive (only once while row 1 is blank).
  const seededTagRef = useRef(false);
  useEffect(() => {
    if (seededTagRef.current || freeTags.length === 0) return;
    seededTagRef.current = true;
    setRows((prev) => fillStock(prev, freeTags));
  }, [freeTags]);

  const breeds = useMemo(() => {
    const herd = herdQuery.data?.cattle ?? [];
    const templates = templatesQuery.data ?? [];
    return [
      ...new Set(
        [...herd.map((c) => c.breed), ...templates.map((m) => m.breed ?? '')].filter(Boolean),
      ),
    ].sort();
  }, [herdQuery.data, templatesQuery.data]);

  const methods = useMemo(() => {
    const wanted = breed.trim().toLocaleLowerCase('vi');
    return [...(templatesQuery.data ?? [])].sort(
      (a, b) =>
        Number((b.breed ?? '').toLocaleLowerCase('vi') === wanted) -
        Number((a.breed ?? '').toLocaleLowerCase('vi') === wanted),
    );
  }, [templatesQuery.data, breed]);

  const spareBarns = useMemo<BarnRoom[]>(() => {
    const barns = overviewQuery.data?.barns ?? [];
    return freeLotBarns(barns, runningLotsQuery.data)
      .filter((b) => b.id !== barn.id)
      .map((b) => ({ id: b.id, name: b.name, free: Math.max(0, b.capacity - b.occupancy) }));
  }, [overviewQuery.data, runningLotsQuery.data, barn.id]);

  const isolationBarns = useMemo<BarnRoom[]>(() => {
    const barns = overviewQuery.data?.barns ?? [];
    return barns
      .filter((b) => b.status === 'ACTIVE' && b.layout?.purpose === 'ISOLATION')
      .map((b) => ({ id: b.id, name: b.name, free: Math.max(0, b.capacity - b.occupancy) }))
      .filter((b) => b.free > 0);
  }, [overviewQuery.data]);

  const activeWorkers = useMemo(
    () => (workersQuery.data?.items ?? []).filter((w) => w.status === 'ACTIVE'),
    [workersQuery.data],
  );
  const busyKeeperLot = useMemo(() => {
    const map = new Map<string, string>();
    for (const k of keepersQuery.data ?? []) map.set(k.membershipId, k.lotName);
    return map;
  }, [keepersQuery.data]);

  // Barns chosen in order: primary + selected spare barns + optional new barn.
  const selectedBarnRooms = useMemo<BarnRoom[]>(() => {
    const byId = new Map(spareBarns.map((b) => [b.id, b]));
    const extra = moreBarnIds.flatMap((id) => {
      const found = byId.get(id);
      return found ? [found] : [];
    });
    return [{ id: barn.id, name: barn.name, free: freeSpaces }, ...extra];
  }, [barn.id, barn.name, freeSpaces, spareBarns, moreBarnIds]);

  const lotNeed = useMemo(() => rows.filter((r) => !r.isolationBarnId).length, [rows]);
  const parsedNewBarn = useMemo(() => {
    if (!newBarn) return null;
    const cap = Number(newBarn.capacity);
    return {
      name: newBarn.name.trim(),
      capacity: Number.isInteger(cap) && cap >= 1 && cap <= 1000 ? cap : 0,
    };
  }, [newBarn]);

  const plan = useMemo(
    () => barnPlan(lotNeed, selectedBarnRooms, parsedNewBarn),
    [lotNeed, selectedBarnRooms, parsedNewBarn],
  );

  const totalLotCapacity = useMemo(
    () =>
      selectedBarnRooms.reduce((sum, b) => sum + b.free, 0) +
      (parsedNewBarn ? parsedNewBarn.capacity : 0),
    [selectedBarnRooms, parsedNewBarn],
  );

  const clearServerErrors = () => {
    if (serverCellErrors.length > 0) setServerCellErrors([]);
    if (serverBarnError) setServerBarnError(null);
    if (serverKeeperError) setServerKeeperError(null);
    if (serverFormError) setServerFormError(null);
  };

  // Validate header fields and table rows.
  const breedBad = breed.trim() === '';
  const ageNum = ageText === '' ? null : Number(ageText);
  const ageBad = ageNum == null || !Number.isInteger(ageNum) || ageNum < 0 || ageNum > 240;
  const priceNum = priceText === '' ? null : Number(priceText);
  const priceBad = priceNum == null || !Number.isFinite(priceNum) || priceNum < 0;

  const newBarnInvalid =
    newBarn != null &&
    (newBarn.name.trim() === '' ||
      !Number.isInteger(Number(newBarn.capacity)) ||
      Number(newBarn.capacity) < 1 ||
      Number(newBarn.capacity) > 1000);

  const clientRowErrors = useMemo(
    () => rowErrors(rows, { free: freeTagSet, known: knownTagSet }),
    [rows, freeTagSet, knownTagSet],
  );

  const mergedRowErrors = useMemo(
    () => [...clientRowErrors, ...serverCellErrors],
    [clientRowErrors, serverCellErrors],
  );

  // Build ordered footer issues list (header → barn → table rows) so every name jumps to its field.
  const issues = useMemo<FormIssue[]>(() => {
    const out: FormIssue[] = [];
    if (breedBad) out.push({ id: 'breed', label: t`Giống`, targetId: 'self-intake-breed' });
    if (ageBad) out.push({ id: 'age', label: t`Tuổi`, targetId: 'self-intake-age' });
    if (priceBad) out.push({ id: 'price', label: t`Giá mỗi con`, targetId: 'self-intake-price' });
    if (plan.short > 0 || newBarnInvalid || serverBarnError) {
      out.push({
        id: 'barn',
        label: t`Chuồng`,
        targetId: newBarnInvalid ? 'self-intake-new-barn-name' : 'self-intake-barn-shortage',
      });
    }
    if (serverKeeperError) {
      out.push({ id: 'keepers', label: t`Người quản lý lô`, targetId: 'self-intake-keepers' });
    }
    const seenRowKeys = new Set<string>();
    for (const err of mergedRowErrors) {
      if (seenRowKeys.has(err.key)) continue;
      seenRowKeys.add(err.key);
      const idx = rows.findIndex((r) => r.key === err.key);
      if (idx < 0) continue;
      const rowNum = idx + 1;
      out.push({
        id: `row-${err.key}`,
        label: t`dòng ${rowNum}`,
        targetId: rowCellId(err.key, err.field),
      });
    }
    return out;
  }, [
    breedBad,
    ageBad,
    priceBad,
    plan.short,
    newBarnInvalid,
    serverBarnError,
    serverKeeperError,
    mergedRowErrors,
    rows,
    t,
  ]);

  // Visible issues in footer: show non-required live errors immediately (e.g., duplicate tags, fever+well,
  // shortage, server errors); once attempted, show all remaining required fields too.
  const visibleIssues = useMemo(() => {
    if (attempted) return issues;
    const blockingNonRequired = new Set<string>();
    if (plan.short > 0 || newBarnInvalid || serverBarnError) blockingNonRequired.add('barn');
    if (serverKeeperError) blockingNonRequired.add('keepers');
    for (const err of mergedRowErrors) {
      if (err.problem !== 'required') blockingNonRequired.add(`row-${err.key}`);
    }
    return issues.filter((issue) => blockingNonRequired.has(issue.id));
  }, [
    attempted,
    issues,
    plan.short,
    newBarnInvalid,
    serverBarnError,
    serverKeeperError,
    mergedRowErrors,
  ]);

  const isDirty = useMemo(() => {
    if (
      breed.trim() !== '' ||
      careTemplateId !== '' ||
      ageText !== '' ||
      priceText !== '' ||
      source.trim() !== '' ||
      keeperIds.length > 0 ||
      moreBarnIds.length > 0 ||
      newBarn != null ||
      rows.length > 1
    ) {
      return true;
    }
    const r = rows[0];
    return (
      r != null &&
      (r.weight.trim() !== '' ||
        r.temperature.trim() !== '' ||
        r.condition.well ||
        r.condition.signs.length > 0 ||
        r.condition.extra.length > 0 ||
        r.tagSource === 'ON_COW')
    );
  }, [breed, careTemplateId, ageText, priceText, source, keeperIds, moreBarnIds, newBarn, rows]);

  const requestClose = useCallback(() => {
    if (enter.isPending) return;
    if (savedResult) {
      onClose();
      return;
    }
    if (isDirty || papers.files.length > 0) {
      setConfirmDiscard(true);
      return;
    }
    onClose();
  }, [enter.isPending, savedResult, isDirty, papers.files.length, onClose]);

  const focusElement = (elementId: string) => {
    const el = document.getElementById(elementId);
    if (!el) return;
    el.scrollIntoView({ behavior: 'smooth', block: 'center' });
    if ('focus' in el && typeof el.focus === 'function') el.focus();
  };

  const handleChangeRow = (key: string, updater: (row: CowRow) => CowRow) => {
    clearServerErrors();
    setRows((prev) => prev.map((r) => (r.key === key ? updater(r) : r)));
  };

  const handleRemoveRow = (key: string) => {
    clearServerErrors();
    setRows((prev) => (prev.length <= 1 ? prev : prev.filter((r) => r.key !== key)));
  };

  const handleAddRow = () => {
    clearServerErrors();
    setRows((prev) => {
      if (prev.length >= MAX_COWS) return prev;
      return fillStock([...prev, newRow(nextRowKey())], freeTags);
    });
  };

  const applyImportedGrid = (startIndex: number, startCol: 0 | 1 | 2, grid: string[][]) => {
    clearServerErrors();
    setImportNotice(null);
    setRows((prev) => {
      const res = applyGridToRows(prev, startIndex, startCol, grid, freeTagSet, nextRowKey);
      if (res.appliedCount === 0) {
        setImportNotice(t`Không thấy dòng dữ liệu nào để điền vào bảng.`);
        return prev;
      }
      const notes: string[] = [];
      if (res.truncated) {
        notes.push(t`Chỉ giữ ${MAX_COWS} con đầu tiên (tối đa ${MAX_COWS} con mỗi lần nhập).`);
      }
      if (res.ignoredConditionCount > 0) {
        const ignoredCount = res.ignoredConditionCount;
        notes.push(
          t`Bỏ qua cột Tình trạng ở ${ignoredCount} dòng không phải “Khoẻ” — chọn triệu chứng trực tiếp trong bảng.`,
        );
      }
      if (notes.length > 0) setImportNotice(notes.join(' '));
      return res.rows;
    });
  };

  const handlePasteGrid = (startIndex: number, startCol: 0 | 1 | 2, clipboardText: string) => {
    applyImportedGrid(startIndex, startCol, parseClipboardGrid(clipboardText));
  };

  const handleImportCsv = (csvText: string) => {
    applyImportedGrid(0, 0, parseCsv(csvText));
  };

  const toggleKeeper = (membershipId: string) => {
    clearServerErrors();
    setKeeperIds((prev) => {
      if (prev.includes(membershipId)) return prev.filter((id) => id !== membershipId);
      if (prev.length >= 2) return prev;
      return [...prev, membershipId];
    });
  };

  const mapServerError = (err: unknown) => {
    if (!(err instanceof ApiError)) {
      setServerFormError(t`Chưa lưu được. Kiểm tra kết nối mạng rồi thử lại.`);
      return;
    }
    const raw = err.serverMessage ?? '';
    // 1. Check Bean Validation map in err.data (keys like cows[0].weightKg).
    if (err.data && typeof err.data === 'object' && !Array.isArray(err.data)) {
      const mapped: RowError[] = [];
      let mappedAny = false;
      for (const [k, v] of Object.entries(err.data as Record<string, unknown>)) {
        const text = typeof v === 'string' ? v : '';
        const match = /^cows\[(\d+)\]\.([A-Za-z]+)$/.exec(k);
        if (match && VALID_ROW_FIELDS.has(match[2])) {
          const row = rows[Number(match[1])];
          if (row) {
            mapped.push({
              key: row.key,
              field: match[2] as RowField,
              problem: 'range',
              text: text || err.message,
            });
            mappedAny = true;
            continue;
          }
        }
        if (k === 'barnId' || k.startsWith('newBarn')) {
          setServerBarnError(text || err.message);
          mappedAny = true;
        } else if (k === 'keeperMembershipIds') {
          setServerKeeperError(text || err.message);
          mappedAny = true;
        }
      }
      if (mapped.length > 0) setServerCellErrors(mapped);
      if (mappedAny) return;
    }

    // 2. Check structured row error "cows[i].field: reason".
    const rowErr = serverRowError(raw, rows);
    if (rowErr) {
      setServerCellErrors([rowErr]);
      focusElement(rowCellId(rowErr.key, rowErr.field));
      return;
    }

    // 3. Check barnId / newBarn / keeperMembershipIds prefixes.
    if (raw.startsWith('barnId:') || raw.startsWith('newBarn:')) {
      const detail = raw.slice(raw.indexOf(':') + 1).trim();
      setServerBarnError(
        raw.includes('empty barn')
          ? t`Chuồng vừa có lô khác hoặc không còn trống. Tải lại hoặc chọn chuồng khác.`
          : raw.includes('free places')
            ? t`Chuồng không còn đủ chỗ trống.`
            : detail || err.message,
      );
      focusElement('self-intake-barn-shortage');
      return;
    }
    if (raw.startsWith('keeperMembershipIds:')) {
      setServerKeeperError(t`Nhân viên đã chọn đang giữ lô khác hoặc không còn hoạt động.`);
      focusElement('self-intake-keepers');
      return;
    }

    // 4. Fallback general error at footer (never wipes typed rows).
    setServerFormError(err.message || t`Chưa lưu được. Thử lại.`);
  };

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setAttempted(true);
    clearServerErrors();

    if (issues.length > 0) {
      focusElement(issues[0].targetId);
      return;
    }

    const usedMoreBarns = plan.rows
      .filter((r) => r.id !== barn.id && r.id !== 'new')
      .map((r) => r.id);
    const usesNewBarn = plan.rows.some((r) => r.id === 'new') && parsedNewBarn != null;
    const readyAttachmentIds = papers.files
      .filter((f) => f.status === 'ready' && f.attachmentId != null)
      .map((f) => f.attachmentId as string);
    const hasPapers = readyAttachmentIds.length > 0 && papers.draftId != null;

    try {
      const result = await enter.mutateAsync({
        idempotencyKey: idempotencyKeyRef.current,
        body: {
          breed: breed.trim(),
          careTemplateId: careTemplateId || null,
          ageMonths: ageNum ?? 0,
          sex,
          pricePerHead: priceNum ?? 0,
          source: source.trim() || null,
          barnId: barn.id,
          moreBarnIds: usedMoreBarns,
          newBarn: usesNewBarn
            ? { name: parsedNewBarn.name, capacity: parsedNewBarn.capacity }
            : null,
          keeperMembershipIds: keeperIds,
          cows: toRequestCows(rows),
          documentDraftId: hasPapers ? papers.draftId : null,
          documents: hasPapers
            ? [{ name: t`Giấy mua bò`, kind: 'INVOICE', attachmentIds: readyAttachmentIds }]
            : null,
        },
      });
      const enteredCount = result.cows;
      const createdLotName = result.lotName;
      onDone?.(t`Đã nhập ${enteredCount} con vào lô ${createdLotName}`);
      setSavedResult(result);
    } catch (err) {
      mapServerError(err);
    }
  };

  const cowCount = rows.length;
  const visibleCount = visibleIssues.length;
  const uploadingPapers = papers.files.some((f) => f.status === 'uploading');
  const showShortageBlock =
    plan.short > 0 || moreBarnIds.length > 0 || newBarn != null || !!serverBarnError;
  const disableSave =
    enter.isPending ||
    uploadingPapers ||
    (attempted && issues.length > 0) ||
    visibleIssues.length > 0;

  return (
    <>
      <PanelDrawer label={title} onClose={requestClose} width={760}>
        <CarePanelHeader
          tile={<Truck className="h-[22px] w-[22px]" aria-hidden />}
          title={title}
          sub={t`Chủ trại tự nhập · còn ${freeSpaces} chỗ`}
          actions={
            !savedResult ? (
              <PaperAttachButton
                label={t`Giấy mua bò`}
                value={papers}
                onChange={setPapers}
                disabled={enter.isPending}
              />
            ) : undefined
          }
          onClose={requestClose}
        />

        {savedResult ? (
          <div className="flex flex-1 flex-col items-center justify-center gap-5 px-8 py-12 text-center">
            <span className="inline-flex h-14 w-14 items-center justify-center rounded-2xl bg-brand-soft text-brand-ink">
              <CheckCircle2 className="h-8 w-8" aria-hidden />
            </span>
            <div className="flex max-w-[440px] flex-col gap-1.5">
              <h3 className="m-0 text-[18px] font-bold text-ink">
                {(() => {
                  const n = savedResult.cows;
                  const lotLabel = savedResult.lotName;
                  return t`Đã nhập ${n} con vào lô ${lotLabel}`;
                })()}
              </h3>
              <p className="m-0 text-[14px] text-ink-muted">
                {(() => {
                  const noTemp = savedResult.withoutTemperature;
                  const noSkin = savedResult.cows;
                  return noTemp > 0
                    ? t`Chưa đo: nhiệt ${noTemp} · quét da ${noSkin}`
                    : t`Chưa đo: quét da ${noSkin}`;
                })()}
              </p>
            </div>
            <div className="flex flex-wrap items-center justify-center gap-3">
              <Button
                type="button"
                variant="brand"
                size="compact"
                onClick={() => {
                  const targetLot = savedResult.lotId;
                  onClose();
                  navigate(`/app/tasks?lot=${targetLot}`);
                }}
              >
                {t`Giao cập nhật thông số cho cả lô`}
                <ArrowRight className="h-4 w-4" aria-hidden />
              </Button>
              <Button type="button" variant="secondary" size="compact" onClick={onClose}>
                {t`Để sau`}
              </Button>
            </div>
          </div>
        ) : (
          <form onSubmit={(e) => void handleSubmit(e)} className="flex min-h-0 flex-1 flex-col">
            <div className="min-h-0 flex-1 space-y-5 overflow-y-auto overflow-x-hidden px-5 py-4">
              {/* General info group (iOS grouped rows, 56px min height) */}
              <section className="flex flex-col gap-1.5">
                <h3 className="m-0 px-1 text-[13px] font-semibold text-ink-muted">
                  {t`Thông tin chung`}
                </h3>
                <div className={groupedListClass}>
                  {/* Giống */}
                  <div className="flex min-h-14 flex-col justify-center gap-1 px-4 py-2">
                    <div className="flex items-center justify-between gap-4">
                      <label
                        htmlFor="self-intake-breed"
                        className="shrink-0 text-[14px] text-ink-muted"
                      >
                        {t`Giống`}
                      </label>
                      <input
                        id="self-intake-breed"
                        list="self-intake-breed-list"
                        type="text"
                        maxLength={100}
                        value={breed}
                        aria-invalid={(attempted && breedBad) || undefined}
                        onChange={(e) => {
                          clearServerErrors();
                          setBreed(e.target.value);
                        }}
                        placeholder={t`Nhập tên giống`}
                        className={`h-9 w-[280px] rounded-lg border bg-surface px-3 text-[14px] font-semibold text-ink outline-none placeholder:font-normal placeholder:text-ink-placeholder focus:border-focus ${
                          attempted && breedBad ? 'border-danger' : 'border-line-strong'
                        }`}
                      />
                      <datalist id="self-intake-breed-list">
                        {breeds.map((b) => (
                          <option key={b} value={b} />
                        ))}
                      </datalist>
                    </div>
                    {attempted && breedBad && (
                      <p className="m-0 text-right text-[12px] font-medium text-danger">
                        {t`Nhập tên giống bò`}
                      </p>
                    )}
                  </div>

                  {/* Phương pháp */}
                  <div className="flex min-h-14 items-center justify-between gap-4 px-4 py-2">
                    <label
                      htmlFor="self-intake-method"
                      className="shrink-0 text-[14px] text-ink-muted"
                    >
                      {t`Phương pháp`}
                    </label>
                    <Select
                      id="self-intake-method"
                      value={careTemplateId}
                      onChange={setCareTemplateId}
                      placeholder={t`Chọn phương pháp`}
                      options={[
                        ...(careTemplateId ? [{ value: '', label: t`Không chọn` }] : []),
                        ...methods.map((m) => ({ value: m.id, label: m.name })),
                      ]}
                      size="sm"
                      className="h-9 w-[280px] rounded-lg px-3 text-[14px] font-semibold"
                    />
                  </div>

                  {/* Tuổi & Giới tính */}
                  <div className="grid min-h-14 grid-cols-2 divide-x divide-line">
                    <div className="flex flex-col justify-center gap-1 px-4 py-2">
                      <div className="flex items-center justify-between gap-3">
                        <label
                          htmlFor="self-intake-age"
                          className="shrink-0 text-[14px] text-ink-muted"
                        >
                          {t`Tuổi (tháng)`}
                        </label>
                        <input
                          id="self-intake-age"
                          type="text"
                          inputMode="numeric"
                          maxLength={3}
                          value={ageText}
                          aria-invalid={(attempted && ageBad) || undefined}
                          onChange={(e) => {
                            clearServerErrors();
                            setAgeText(e.target.value.replace(/\D/g, '').slice(0, 3));
                          }}
                          placeholder={t`Nhập số tháng`}
                          className={`h-9 w-[130px] rounded-lg border bg-surface px-3 text-right text-[14px] font-semibold text-ink tabular-nums outline-none placeholder:font-normal placeholder:text-ink-placeholder focus:border-focus ${
                            attempted && ageBad ? 'border-danger' : 'border-line-strong'
                          }`}
                        />
                      </div>
                      {attempted && ageBad && (
                        <p className="m-0 text-right text-[12px] font-medium text-danger">
                          {t`Từ 0 đến 240 tháng`}
                        </p>
                      )}
                    </div>

                    <div className="flex items-center justify-between gap-3 px-4 py-2">
                      <span className="shrink-0 text-[14px] text-ink-muted">{t`Giới tính`}</span>
                      <div className="inline-flex rounded-lg bg-surface-sunken p-0.5">
                        <button
                          type="button"
                          aria-pressed={sex === 'MALE'}
                          onClick={() => setSex('MALE')}
                          className={`h-8 cursor-pointer rounded-md border-0 px-3 text-[13.5px] font-semibold ${
                            sex === 'MALE'
                              ? 'bg-surface text-brand-ink shadow-xs'
                              : 'bg-transparent text-ink-muted hover:text-ink'
                          }`}
                        >
                          {t`Đực`}
                        </button>
                        <button
                          type="button"
                          aria-pressed={sex === 'FEMALE'}
                          onClick={() => setSex('FEMALE')}
                          className={`h-8 cursor-pointer rounded-md border-0 px-3 text-[13.5px] font-semibold ${
                            sex === 'FEMALE'
                              ? 'bg-surface text-brand-ink shadow-xs'
                              : 'bg-transparent text-ink-muted hover:text-ink'
                          }`}
                        >
                          {t`Cái`}
                        </button>
                      </div>
                    </div>
                  </div>

                  {/* Giá mỗi con */}
                  <div className="flex min-h-14 flex-col justify-center gap-1 px-4 py-2">
                    <div className="flex items-center justify-between gap-4">
                      <label
                        htmlFor="self-intake-price"
                        className="shrink-0 text-[14px] text-ink-muted"
                      >
                        {t`Giá mỗi con (đ)`}
                      </label>
                      <input
                        id="self-intake-price"
                        type="text"
                        inputMode="numeric"
                        maxLength={16}
                        value={priceText ? Number(priceText).toLocaleString('vi-VN') : ''}
                        aria-invalid={(attempted && priceBad) || undefined}
                        onChange={(e) => {
                          clearServerErrors();
                          setPriceText(e.target.value.replace(/\D/g, '').slice(0, 12));
                        }}
                        placeholder={t`Nhập giá mỗi con`}
                        className={`h-9 w-[280px] rounded-lg border bg-surface px-3 text-right text-[14px] font-semibold text-ink tabular-nums outline-none placeholder:font-normal placeholder:text-ink-placeholder focus:border-focus ${
                          attempted && priceBad ? 'border-danger' : 'border-line-strong'
                        }`}
                      />
                    </div>
                    {attempted && priceBad && (
                      <p className="m-0 text-right text-[12px] font-medium text-danger">
                        {t`Nhập giá mua mỗi con (0 nếu tặng)`}
                      </p>
                    )}
                  </div>

                  {/* Nguồn */}
                  <div className="flex min-h-14 items-center justify-between gap-4 px-4 py-2">
                    <label
                      htmlFor="self-intake-source"
                      className="shrink-0 text-[14px] text-ink-muted"
                    >
                      {t`Nguồn`}
                    </label>
                    <input
                      id="self-intake-source"
                      type="text"
                      maxLength={200}
                      value={source}
                      onChange={(e) => setSource(e.target.value)}
                      placeholder={t`Nhập tên bên bán`}
                      className="h-9 w-[280px] rounded-lg border border-line-strong bg-surface px-3 text-[14px] font-semibold text-ink outline-none placeholder:font-normal placeholder:text-ink-placeholder focus:border-focus"
                    />
                  </div>

                  {/* Người quản lý lô (0-2) */}
                  <div
                    id="self-intake-keepers"
                    className="flex min-h-14 flex-col justify-center gap-2 px-4 py-2.5"
                  >
                    <div className="flex items-center justify-between gap-4">
                      <span className="shrink-0 text-[14px] text-ink-muted">{t`Người quản lý lô`}</span>
                      <span className="text-[12.5px] font-semibold text-ink-muted">
                        {(() => {
                          const selected = keeperIds.length;
                          return selected > 0 ? t`Đã chọn ${selected}/2` : t`Chọn 0–2 nhân viên`;
                        })()}
                      </span>
                    </div>
                    {activeWorkers.length > 0 && (
                      <div className="flex flex-wrap gap-1.5">
                        {activeWorkers.map((w) => {
                          const membershipId = w.id;
                          const on = keeperIds.includes(membershipId);
                          const otherLot = busyKeeperLot.get(membershipId);
                          const locked = !on && (!!otherLot || keeperIds.length >= 2);
                          const workerName = w.farmDisplayName || w.displayName || w.username;
                          const btn = (
                            <button
                              key={membershipId}
                              type="button"
                              role="checkbox"
                              aria-checked={on}
                              disabled={locked}
                              onClick={() => toggleKeeper(membershipId)}
                              className={`inline-flex h-8 cursor-pointer items-center gap-1.5 rounded-lg border px-2.5 text-[13px] font-semibold transition-colors disabled:cursor-not-allowed disabled:opacity-45 ${
                                on
                                  ? 'border-brand bg-surface text-brand-ink'
                                  : 'border-line-strong bg-surface text-ink hover:bg-surface-sunken'
                              }`}
                            >
                              {on && (
                                <Check
                                  className="h-3.5 w-3.5 shrink-0 text-brand-ink"
                                  aria-hidden
                                />
                              )}
                              <span className="max-w-[160px] truncate">{workerName}</span>
                            </button>
                          );
                          return otherLot ? (
                            <Tooltip key={membershipId} label={t`Đang giữ lô ${otherLot}`}>
                              <span>{btn}</span>
                            </Tooltip>
                          ) : (
                            btn
                          );
                        })}
                      </div>
                    )}
                    {serverKeeperError && (
                      <p role="alert" className="m-0 text-[12px] font-semibold text-danger">
                        {serverKeeperError}
                      </p>
                    )}
                  </div>

                  {/* Chuồng + BarnShortage */}
                  <div className="flex flex-col">
                    <div className="flex min-h-14 items-center justify-between gap-4 px-4 py-2">
                      <span className="shrink-0 text-[14px] text-ink-muted">{t`Chuồng`}</span>
                      <span className="text-[14px] font-semibold text-ink">
                        {t`${barnName} · còn ${freeSpaces} chỗ`}
                      </span>
                    </div>
                    {showShortageBlock && (
                      <BarnShortage
                        need={lotNeed}
                        plan={plan}
                        spare={spareBarns}
                        more={moreBarnIds}
                        onMore={(ids) => {
                          clearServerErrors();
                          setMoreBarnIds(ids);
                        }}
                        newBarn={newBarn}
                        onNewBarn={(v) => {
                          clearServerErrors();
                          setNewBarn(v);
                        }}
                        error={serverBarnError ?? undefined}
                        primaryName={barnName}
                        primaryFree={freeSpaces}
                      />
                    )}
                  </div>
                </div>
              </section>

              {/* Per-cow table */}
              <section className="flex flex-col gap-1.5">
                <div className="flex items-baseline justify-between px-1">
                  <h3 className="m-0 text-[13px] font-semibold text-ink-muted">
                    {t`Danh sách từng con theo giấy bên bán`}
                  </h3>
                  <span className="text-[12.5px] font-semibold text-ink-muted tabular-nums">
                    {t`${cowCount} con`}
                  </span>
                </div>
                <SelfIntakeTable
                  rows={rows}
                  freeTags={freeTags}
                  isolationBarns={isolationBarns}
                  errors={mergedRowErrors}
                  lotCapacity={totalLotCapacity}
                  showRequired={attempted}
                  importNotice={importNotice}
                  onChangeRow={handleChangeRow}
                  onRemoveRow={handleRemoveRow}
                  onAddRow={handleAddRow}
                  onPasteGrid={handlePasteGrid}
                  onImportCsv={handleImportCsv}
                  onJumpToShortage={() => focusElement('self-intake-barn-shortage')}
                />
              </section>
            </div>

            {/* Sticky footer: error counter + jump buttons on left, primary submit on right */}
            <footer className="flex shrink-0 flex-wrap items-center justify-between gap-3 border-t border-line bg-surface px-5 py-3">
              <div className="min-w-0 flex-1">
                {visibleCount > 0 ? (
                  <p
                    role="alert"
                    className="m-0 flex flex-wrap items-center gap-x-1.5 gap-y-1 text-[13px] font-semibold text-danger"
                  >
                    <span>{t`Còn ${visibleCount} chỗ cần sửa:`}</span>
                    {visibleIssues.map((issue, idx) => (
                      <React.Fragment key={issue.id}>
                        {idx > 0 && <span aria-hidden>·</span>}
                        <button
                          type="button"
                          onClick={() => focusElement(issue.targetId)}
                          className="cursor-pointer border-0 bg-transparent p-0 text-[13px] font-semibold text-danger underline decoration-danger/40 underline-offset-2 hover:decoration-danger focus-visible:outline-2 focus-visible:outline-focus"
                        >
                          {issue.label}
                        </button>
                      </React.Fragment>
                    ))}
                  </p>
                ) : serverFormError ? (
                  <p role="alert" className="m-0 text-[13px] font-semibold text-danger">
                    {serverFormError}
                  </p>
                ) : (
                  <span className="text-[13px] font-medium text-ink-muted">
                    {t`Bò sẽ vào đàn và mở lô mới ngay khi lưu`}
                  </span>
                )}
              </div>
              <Button type="submit" variant="brand" size="compact" disabled={disableSave}>
                {enter.isPending
                  ? t`Đang lưu…`
                  : uploadingPapers
                    ? t`Đang tải file…`
                    : t`Lưu · nhập ${cowCount} con`}
              </Button>
            </footer>
          </form>
        )}
      </PanelDrawer>

      {confirmDiscard && (
        <ConfirmDialog
          title={t`Bỏ các dòng đã nhập?`}
          body={t`Thông tin bạn vừa nhập trong khung này chưa được lưu.`}
          confirm={t`Bỏ và đóng`}
          cancel={t`Tiếp tục nhập`}
          danger
          onConfirm={() => {
            setConfirmDiscard(false);
            onClose();
          }}
          onClose={() => setConfirmDiscard(false)}
        />
      )}
    </>
  );
};
