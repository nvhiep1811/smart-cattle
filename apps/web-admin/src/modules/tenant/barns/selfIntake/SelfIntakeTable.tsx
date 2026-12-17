import { useLingui } from '@lingui/react/macro';
import React, { useMemo, useRef, useState } from 'react';
import { Download, HelpCircle, Plus, ShieldAlert, Trash2, Upload } from 'lucide-react';
import { ConditionPicker } from '@/components/domain/ConditionPicker';
import { Select } from '@/components/ui/Select';
import { Tooltip } from '@/components/ui/Tooltip';
import { useHealthSigns } from '@/hooks/queries/tenant/useHealthCases';
import {
  MAX_COWS,
  isFever,
  normalizeCode,
  rowCellId,
  settleRow,
  type BarnRoom,
  type CowRow,
  type RowError,
  type TagSource,
} from './rows';
import { buildCsvTemplate, isGridPaste } from './spreadsheet';

export interface SelfIntakeTableProps {
  rows: CowRow[];
  freeTags: string[];
  isolationBarns: BarnRoom[];
  errors: RowError[];
  /** Number of non-isolation places available across the selected barns + new barn. */
  lotCapacity: number;
  showRequired: boolean;
  /** Non-destructive import/paste status notice shown under the toolbar when relevant. */
  importNotice?: string | null;
  onChangeRow: (key: string, updater: (row: CowRow) => CowRow) => void;
  onRemoveRow: (key: string) => void;
  onAddRow: () => void;
  onPasteGrid?: (startIndex: number, startCol: 0 | 1 | 2, clipboardText: string) => void;
  onImportCsv?: (csvText: string) => void;
  onJumpToShortage: () => void;
}

/**
 * Editable per-cow table inside SelfIntakeDrawer:
 * columns #, Thẻ tai (Thẻ kho / Thẻ mang sẵn), Cân (kg), Nhiệt (°C), Tình trạng, delete row.
 * Locks Khoẻ at ≥ 39,5 °C, surfaces inline isolation barn option on contagious signs, and highlights excess rows.
 */
export const SelfIntakeTable: React.FC<SelfIntakeTableProps> = ({
  rows,
  freeTags,
  isolationBarns,
  errors,
  lotCapacity,
  showRequired,
  importNotice,
  onChangeRow,
  onRemoveRow,
  onAddRow,
  onPasteGrid,
  onImportCsv,
  onJumpToShortage,
}) => {
  const { t } = useLingui();
  const csvInputRef = useRef<HTMLInputElement>(null);
  const [guideOpen, setGuideOpen] = useState(false);
  const { data: signsData } = useHealthSigns();

  const handleDownloadTemplate = () => {
    const blob = new Blob([buildCsvTemplate()], { type: 'text/csv;charset=utf-8' });
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = 'mau-nhap-bo.csv';
    document.body.appendChild(a);
    a.click();
    a.remove();
    setTimeout(() => URL.revokeObjectURL(url), 10_000);
  };

  const handleCsvPicked = async (files: FileList | null) => {
    const file = files?.[0];
    if (csvInputRef.current) csvInputRef.current.value = '';
    if (!file || !onImportCsv) return;
    const text = await file.text();
    onImportCsv(text);
  };

  const maybeHandlePaste = (
    e: React.ClipboardEvent<HTMLElement>,
    rowIdx: number,
    col: 0 | 1 | 2,
  ) => {
    if (!onPasteGrid || e.defaultPrevented) return;
    const text = e.clipboardData.getData('text/plain');
    if (!isGridPaste(text)) return;
    e.preventDefault();
    onPasteGrid(rowIdx, col, text);
  };
  const contagiousCodes = useMemo(
    () => new Set((signsData ?? []).filter((s) => s.contagious).map((s) => s.code)),
    [signsData],
  );

  const errorMap = useMemo(() => {
    const map = new Map<string, RowError>();
    for (const err of errors) {
      const k = `${err.key}:${err.field}`;
      if (!map.has(k)) map.set(k, err);
    }
    return map;
  }, [errors]);

  const errorText = (err: RowError | undefined): string | null => {
    if (!err) return null;
    if (err.problem === 'required' && !showRequired) return null;
    if (err.text) return err.text;
    switch (err.problem) {
      case 'required':
        return err.field === 'earTagCode' ? t`Chọn hoặc nhập mã thẻ` : t`Nhập cân nặng`;
      case 'badCode':
        return t`Chỉ gồm chữ, số và dấu gạch ngang`;
      case 'twice':
        return t`Trùng mã thẻ ở dòng trên`;
      case 'notFree':
        return t`Thẻ không còn trống trong kho`;
      case 'known':
        return t`Mã thẻ đã tồn tại ở trại`;
      case 'range':
        return err.field === 'weightKg' ? t`Từ 30 đến 1.500 kg` : t`Từ 30 đến 45 °C`;
      case 'wellWithFever':
        return t`Đang sốt, không chọn Khoẻ được`;
      default:
        return t`Giá trị chưa hợp lệ`;
    }
  };

  // Track which non-isolation rows exceed lotCapacity so excess rows highlight and jump to BarnShortage.
  const overflowKeys = useMemo(() => {
    const out = new Set<string>();
    let used = 0;
    for (const row of rows) {
      if (row.isolationBarnId) continue;
      used += 1;
      if (used > lotCapacity) out.add(row.key);
    }
    return out;
  }, [rows, lotCapacity]);

  const usedStockByOthers = (selfKey: string) => {
    const set = new Set<string>();
    for (const r of rows) {
      if (r.key === selfKey) continue;
      const code = normalizeCode(r.tagSource, r.code);
      if (code) set.add(code);
    }
    return set;
  };

  return (
    <div className="flex flex-col gap-2">
      {/* Toolbar: sample CSV template, format guide, and CSV import (fills table only, never saves) */}
      <div className="flex flex-wrap items-center justify-end gap-2">
        <button
          type="button"
          onClick={() => setGuideOpen((prev) => !prev)}
          aria-expanded={guideOpen}
          className="inline-flex h-8 cursor-pointer items-center gap-1.5 rounded-lg border border-line-strong bg-surface px-2.5 text-[12.5px] font-semibold text-ink-muted hover:bg-surface-sunken hover:text-ink"
        >
          <HelpCircle className="h-3.5 w-3.5" aria-hidden />
          {t`Hướng dẫn CSV`}
        </button>
        <button
          type="button"
          onClick={handleDownloadTemplate}
          className="inline-flex h-8 cursor-pointer items-center gap-1.5 rounded-lg border border-line-strong bg-surface px-2.5 text-[12.5px] font-semibold text-ink hover:bg-surface-sunken"
        >
          <Download className="h-3.5 w-3.5" aria-hidden />
          {t`File mẫu`}
        </button>
        <input
          ref={csvInputRef}
          type="file"
          accept=".csv,text/csv,text/plain"
          className="sr-only"
          onChange={(e) => void handleCsvPicked(e.target.files)}
        />
        <button
          type="button"
          onClick={() => csvInputRef.current?.click()}
          className="inline-flex h-8 cursor-pointer items-center gap-1.5 rounded-lg border border-line-strong bg-surface px-2.5 text-[12.5px] font-semibold text-brand-ink hover:bg-surface-sunken"
        >
          <Upload className="h-3.5 w-3.5" aria-hidden />
          {t`Nhập CSV`}
        </button>
      </div>

      {guideOpen && (
        <div className="rounded-xl border border-line bg-surface-sunken px-3.5 py-2.5 text-[12.5px] leading-5 text-ink">
          <p className="m-0 font-semibold text-ink">{t`Cách điền bảng tính hoặc file CSV`}</p>
          <ul className="m-0 mt-1 flex list-disc flex-col gap-0.5 pl-4 text-ink-muted">
            <li>{t`Thứ tự 4 cột: Mã thẻ tai · Cân (kg) · Nhiệt (°C) · Tình trạng.`}</li>
            <li>{t`Đơn vị: cân bằng kg (30–1.500), nhiệt bằng °C (30–45), nhận cả dấu chấm và dấu phẩy thập phân.`}</li>
            <li>{t`Cột Tình trạng chỉ nhận “Khoẻ” hoặc để trống; nếu có triệu chứng, chọn trực tiếp trong bảng sau khi đổ.`}</li>
            <li>{t`Dán trực tiếp (Ctrl+V) từ Excel / Google Sheets / bảng trên Zalo vào bất kỳ ô nào của bảng, hoặc lưu CSV (dấu , hoặc ;) rồi bấm Nhập CSV. Tối đa 50 con.`}</li>
          </ul>
        </div>
      )}

      {importNotice && (
        <p
          role="status"
          className="m-0 text-[12.5px] font-medium text-[#b45309] dark:text-[#fbbf24]"
        >
          {importNotice}
        </p>
      )}

      <div className="overflow-hidden rounded-xl bg-surface shadow-[0_0_0_1px_color-mix(in_srgb,var(--color-line)_75%,transparent)]">
        <table className="w-full table-fixed border-collapse text-left text-[13.5px]">
          <colgroup>
            <col className="w-9" />
            <col className="w-[266px]" />
            <col className="w-[96px]" />
            <col className="w-[92px]" />
            <col />
            <col className="w-10" />
          </colgroup>
          <thead>
            <tr className="border-b border-line text-[12px] font-semibold text-ink-muted">
              <th className="px-2 py-2.5 text-center">#</th>
              <th className="px-2 py-2.5">{t`Thẻ tai`}</th>
              <th className="whitespace-nowrap px-2 py-2.5">{t`Cân (kg)`}</th>
              <th className="whitespace-nowrap px-2 py-2.5">{t`Nhiệt (°C)`}</th>
              <th className="px-2 py-2.5">{t`Tình trạng`}</th>
              <th className="px-1.5 py-2.5" aria-label={t`Xoá dòng`} />
            </tr>
          </thead>
          <tbody className="divide-y divide-line">
            {rows.map((row, index) => {
              const rowNum = index + 1;
              const tagErr = errorText(errorMap.get(`${row.key}:earTagCode`));
              const weightErr = errorText(errorMap.get(`${row.key}:weightKg`));
              const tempErr = errorText(errorMap.get(`${row.key}:temperature`));
              const healthErr = errorText(errorMap.get(`${row.key}:healthy`));
              const isoErr = errorText(errorMap.get(`${row.key}:isolationBarnId`));
              const fever = isFever(row);
              const overflow = overflowKeys.has(row.key);
              const hasContagious = row.condition.signs.some((code) => contagiousCodes.has(code));
              const others = usedStockByOthers(row.key);
              const stockOptions = freeTags.filter((c) => c === row.code || !others.has(c));

              const switchSource = (nextSource: TagSource) => {
                onChangeRow(row.key, (prev) => {
                  if (prev.tagSource === nextSource) return prev;
                  if (nextSource === 'STOCK') {
                    const nextFree = freeTags.find((c) => !others.has(c)) ?? '';
                    return { ...prev, tagSource: 'STOCK', code: nextFree };
                  }
                  return { ...prev, tagSource: 'ON_COW', code: '' };
                });
              };

              return (
                <React.Fragment key={row.key}>
                  <tr className={`align-top ${overflow ? 'bg-[#d97706]/8' : ''}`}>
                    <td className="px-2.5 py-2.5 text-center font-semibold text-ink-muted tabular-nums">
                      <span className="inline-flex h-9 items-center justify-center">{rowNum}</span>
                    </td>

                    {/* Thẻ tai. A table pasted while a tag picker has focus (Thẻ kho is a button, not a text field)
                        lands here too: each pasted code picks its own source. */}
                    <td className="px-2 py-2.5" onPaste={(e) => maybeHandlePaste(e, index, 0)}>
                      <div className="flex min-w-0 items-center gap-1.5">
                        <Select
                          aria-label={t`Nguồn thẻ dòng ${rowNum}`}
                          value={row.tagSource}
                          onChange={(val) => switchSource(val as TagSource)}
                          options={[
                            { value: 'STOCK', label: t`Thẻ kho` },
                            { value: 'ON_COW', label: t`Thẻ mang sẵn` },
                          ]}
                          size="sm"
                          className="h-9 w-[122px] shrink-0 bg-surface-sunken px-2 text-[12.5px] font-semibold"
                        />
                        {row.tagSource === 'STOCK' ? (
                          <Select
                            id={rowCellId(row.key, 'earTagCode')}
                            aria-label={t`Mã thẻ kho dòng ${rowNum}`}
                            aria-invalid={!!tagErr || undefined}
                            value={row.code}
                            onChange={(val) =>
                              onChangeRow(row.key, (prev) => ({ ...prev, code: val }))
                            }
                            placeholder={t`Chọn thẻ kho`}
                            options={stockOptions.map((code) => ({ value: code, label: code }))}
                            size="sm"
                            className={`h-9 min-w-0 flex-1 px-2.5 text-[13.5px] font-semibold tabular-nums ${
                              tagErr ? 'border-danger ring-1 ring-danger/30' : ''
                            }`}
                          />
                        ) : (
                          <input
                            id={rowCellId(row.key, 'earTagCode')}
                            type="text"
                            maxLength={80}
                            aria-label={t`Mã thẻ mang sẵn dòng ${rowNum}`}
                            aria-invalid={!!tagErr || undefined}
                            value={row.code}
                            onChange={(e) =>
                              onChangeRow(row.key, (prev) => ({ ...prev, code: e.target.value }))
                            }
                            onPaste={(e) => maybeHandlePaste(e, index, 0)}
                            placeholder={t`Nhập mã thẻ`}
                            className={`h-9 min-w-0 flex-1 rounded-lg border bg-surface px-2.5 text-[13.5px] font-semibold text-ink outline-none placeholder:font-normal placeholder:text-ink-placeholder focus:border-focus ${
                              tagErr ? 'border-danger' : 'border-line-strong'
                            }`}
                          />
                        )}
                      </div>
                      {tagErr && (
                        <p className="m-0 mt-1 text-[12px] font-medium text-danger">{tagErr}</p>
                      )}
                    </td>

                    {/* Cân (kg) */}
                    <td className="px-2 py-2.5">
                      <input
                        id={rowCellId(row.key, 'weightKg')}
                        type="text"
                        inputMode="decimal"
                        aria-label={t`Cân dòng ${rowNum}`}
                        aria-invalid={!!weightErr || undefined}
                        value={row.weight}
                        onChange={(e) =>
                          onChangeRow(row.key, (prev) => ({ ...prev, weight: e.target.value }))
                        }
                        onPaste={(e) => maybeHandlePaste(e, index, 1)}
                        placeholder={t`Nhập cân`}
                        className={`h-9 w-full rounded-lg border bg-surface px-2.5 text-right text-[13.5px] font-semibold text-ink tabular-nums outline-none placeholder:font-normal placeholder:text-ink-placeholder focus:border-focus ${
                          weightErr ? 'border-danger' : 'border-line-strong'
                        }`}
                      />
                      {weightErr && (
                        <p className="m-0 mt-1 text-[12px] font-medium text-danger">{weightErr}</p>
                      )}
                    </td>

                    {/* Nhiệt (°C) */}
                    <td className="px-2 py-2.5">
                      <input
                        id={rowCellId(row.key, 'temperature')}
                        type="text"
                        inputMode="decimal"
                        aria-label={t`Nhiệt độ dòng ${rowNum}`}
                        aria-invalid={!!tempErr || undefined}
                        value={row.temperature}
                        onChange={(e) => {
                          const temperature = e.target.value;
                          onChangeRow(row.key, (prev) => settleRow({ ...prev, temperature }));
                        }}
                        onPaste={(e) => maybeHandlePaste(e, index, 2)}
                        placeholder="—"
                        className={`h-9 w-full rounded-lg border bg-surface px-2.5 text-right text-[13.5px] font-semibold tabular-nums outline-none placeholder:font-normal placeholder:text-ink-placeholder focus:border-focus ${
                          tempErr
                            ? 'border-danger text-danger'
                            : fever
                              ? 'border-line-strong text-danger'
                              : 'border-line-strong text-ink'
                        }`}
                      />
                      {tempErr && (
                        <p className="m-0 mt-1 text-[12px] font-medium text-danger">{tempErr}</p>
                      )}
                    </td>

                    {/* Tình trạng */}
                    <td className="px-2 py-2.5">
                      <ConditionPicker
                        id={rowCellId(row.key, 'healthy')}
                        value={row.condition}
                        wellLocked={fever}
                        invalid={!!healthErr}
                        onChange={(condition) =>
                          onChangeRow(row.key, (prev) => {
                            const nextHasSignals =
                              condition.signs.length > 0 ||
                              condition.extra.length > 0 ||
                              isFever(prev);
                            return {
                              ...prev,
                              condition,
                              isolationBarnId: nextHasSignals ? prev.isolationBarnId : null,
                            };
                          })
                        }
                      />
                      {healthErr && (
                        <p className="m-0 mt-1 text-[12px] font-medium text-danger">{healthErr}</p>
                      )}
                    </td>

                    {/* Delete row */}
                    <td className="px-2 py-2.5 text-center">
                      <Tooltip label={t`Xoá dòng`}>
                        <button
                          type="button"
                          disabled={rows.length <= 1}
                          aria-label={t`Xoá dòng ${rowNum}`}
                          onClick={() => onRemoveRow(row.key)}
                          className="inline-flex h-9 w-8 cursor-pointer items-center justify-center rounded-lg border-0 bg-transparent text-ink-muted hover:bg-surface-sunken hover:text-danger disabled:cursor-not-allowed disabled:opacity-35"
                        >
                          <Trash2 className="h-4 w-4" aria-hidden />
                        </button>
                      </Tooltip>
                    </td>
                  </tr>

                  {/* Contagious isolation prompt / overflow notice sub-row */}
                  {(hasContagious || row.isolationBarnId || isoErr || overflow) && (
                    <tr className={overflow ? 'bg-[#d97706]/8' : 'bg-surface-sunken/40'}>
                      <td />
                      <td colSpan={5} className="px-2 pb-2.5 pt-0.5 text-[12.5px]">
                        <div className="flex flex-wrap items-center gap-x-4 gap-y-1.5">
                          {(hasContagious || row.isolationBarnId || isoErr) &&
                            (isolationBarns.length === 1 ? (
                              <label className="inline-flex cursor-pointer items-center gap-1.5 font-semibold text-danger">
                                <input
                                  id={rowCellId(row.key, 'isolationBarnId')}
                                  type="checkbox"
                                  checked={row.isolationBarnId === isolationBarns[0].id}
                                  onChange={(e) =>
                                    onChangeRow(row.key, (prev) => ({
                                      ...prev,
                                      isolationBarnId: e.target.checked
                                        ? isolationBarns[0].id
                                        : null,
                                    }))
                                  }
                                />
                                <ShieldAlert className="h-3.5 w-3.5 shrink-0" aria-hidden />
                                <span>
                                  {(() => {
                                    const isoName = isolationBarns[0].name;
                                    return t`Chuyển sang ${isoName}`;
                                  })()}
                                </span>
                              </label>
                            ) : isolationBarns.length > 1 ? (
                              <div className="inline-flex items-center gap-2 font-semibold text-danger">
                                <ShieldAlert className="h-3.5 w-3.5 shrink-0" aria-hidden />
                                <span>{t`Chuyển sang chuồng cách ly:`}</span>
                                <Select
                                  id={rowCellId(row.key, 'isolationBarnId')}
                                  aria-label={t`Chuồng cách ly dòng ${rowNum}`}
                                  value={row.isolationBarnId ?? ''}
                                  onChange={(val) =>
                                    onChangeRow(row.key, (prev) => ({
                                      ...prev,
                                      isolationBarnId: val || null,
                                    }))
                                  }
                                  options={[
                                    { value: '', label: t`Không chuyển` },
                                    ...isolationBarns.map((b) => {
                                      const isoName = b.name;
                                      const isoFree = b.free;
                                      return {
                                        value: b.id,
                                        label: t`${isoName} (còn ${isoFree} chỗ)`,
                                      };
                                    }),
                                  ]}
                                  size="sm"
                                  className="h-8 text-[12.5px] font-semibold"
                                />
                              </div>
                            ) : (
                              <span className="font-medium text-ink-muted">
                                {t`Trại chưa có chuồng cách ly còn chỗ.`}
                              </span>
                            ))}

                          {isoErr && <span className="font-semibold text-danger">{isoErr}</span>}

                          {overflow && (
                            <button
                              type="button"
                              onClick={onJumpToShortage}
                              className="cursor-pointer border-0 bg-transparent p-0 text-[12.5px] font-semibold text-[#b45309] underline underline-offset-2 dark:text-[#fbbf24]"
                            >
                              {t`Vượt chỗ trống của chuồng · chọn thêm hoặc tạo chuồng mới`}
                            </button>
                          )}
                        </div>
                      </td>
                    </tr>
                  )}
                </React.Fragment>
              );
            })}
          </tbody>
        </table>
      </div>

      <div className="flex items-center justify-between gap-2 px-1">
        <button
          type="button"
          disabled={rows.length >= MAX_COWS}
          onClick={onAddRow}
          className="inline-flex h-9 cursor-pointer items-center gap-1.5 rounded-lg border border-line-strong bg-surface px-3 text-[13.5px] font-semibold text-brand-ink hover:bg-surface-sunken disabled:cursor-not-allowed disabled:opacity-45"
        >
          <Plus className="h-4 w-4" aria-hidden />
          {t`Thêm dòng`}
        </button>
        <span className="text-[12.5px] font-semibold text-ink-muted tabular-nums">
          {(() => {
            const count = rows.length;
            return t`${count}/${MAX_COWS} con`;
          })()}
        </span>
      </div>
    </div>
  );
};
