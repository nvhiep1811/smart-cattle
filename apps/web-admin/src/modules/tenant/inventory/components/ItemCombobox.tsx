import { useLingui } from '@lingui/react/macro';
import React, {
  useCallback,
  useEffect,
  useId,
  useLayoutEffect,
  useMemo,
  useRef,
  useState,
} from 'react';
import { createPortal } from 'react-dom';
import { Check, ChevronDown, Plus, X } from 'lucide-react';
import type { StockItem } from '@/api/tenant/inventory';
import {
  canCreateItemName,
  filterStockItems,
  findExactItemMatch,
  normalizeItemName,
} from '../itemSearch';

const MENU_MAX_HEIGHT = 276;
const GAP = 6;

const boxesFixed = (el: Element) => {
  const cs = getComputedStyle(el);
  return (
    cs.transform !== 'none' ||
    cs.filter !== 'none' ||
    (cs.backdropFilter ?? 'none') !== 'none' ||
    cs.perspective !== 'none' ||
    /paint|layout|strict|content/.test(cs.contain)
  );
};

export type ItemSelection = { kind: 'existing'; itemId: string } | { kind: 'new'; name: string };

interface ItemComboboxProps {
  id: string;
  items: StockItem[];
  selection: ItemSelection;
  onChange: (next: ItemSelection) => void;
  disabled?: boolean;
}

/**
 * Searchable + creatable combobox for "Mặt hàng" in the Nhập kho dialog.
 * Allows picking an existing feed/medication (accent-insensitive Vietnamese search) or typing a
 * brand-new item name to create and receive in one flow. Renders its popup inside the enclosing
 * <dialog> top-layer so it is never clipped or hidden behind the modal backdrop.
 */
export const ItemCombobox: React.FC<ItemComboboxProps> = ({
  id,
  items,
  selection,
  onChange,
  disabled = false,
}) => {
  const { t } = useLingui();
  const listId = useId();
  const wrapRef = useRef<HTMLDivElement>(null);
  const inputRef = useRef<HTMLInputElement>(null);
  const menuRef = useRef<HTMLDivElement>(null);

  const selectedItem =
    selection.kind === 'existing' ? items.find((i) => i.itemId === selection.itemId) : undefined;
  const externalText = selection.kind === 'existing' ? (selectedItem?.name ?? '') : selection.name;

  const [open, setOpen] = useState(false);
  const [dirty, setDirty] = useState(false);
  const [draft, setDraft] = useState(externalText);
  const [active, setActive] = useState(0);
  const [host, setHost] = useState<HTMLElement | null>(null);
  const [place, setPlace] = useState<React.CSSProperties>({});

  // Keep input text synced whenever the parent selection changes while the user is not mid-search.
  const inputValue = dirty ? draft : externalText;

  const filtered = useMemo(
    () => (dirty ? filterStockItems(items, draft) : items),
    [dirty, draft, items],
  );
  const cleanDraft = normalizeItemName(inputValue);
  const offerCreate = dirty && canCreateItemName(items, inputValue);
  const totalOptions = filtered.length + (offerCreate ? 1 : 0);

  const measure = useCallback(() => {
    const el = wrapRef.current;
    if (!el) return;
    const rect = el.getBoundingClientRect();
    const dialog = el.closest('dialog');
    setHost(dialog);
    const box = dialog && boxesFixed(dialog) ? dialog.getBoundingClientRect() : null;
    const top = box?.top ?? 0;
    const left = box?.left ?? 0;
    const bottom = box?.bottom ?? window.innerHeight;
    const below = bottom - rect.bottom - GAP;
    const above = rect.top - top - GAP;
    const estHeight = Math.min(MENU_MAX_HEIGHT, Math.max(1, totalOptions) * 44 + 12);
    const up = below < estHeight && above > below;
    setPlace({
      width: rect.width,
      maxHeight: Math.max(120, Math.min(MENU_MAX_HEIGHT, (up ? above : below) - 8)),
      ...(up ? { bottom: bottom - rect.top + GAP } : { top: rect.bottom - top + GAP }),
      left: rect.left - left,
    });
  }, [totalOptions]);

  const openMenu = () => {
    if (disabled) return;
    measure();
    setOpen(true);
    setActive(0);
  };

  const commitDraftAndClose = useCallback(() => {
    setOpen(false);
    if (!dirty) return;
    const trimmed = normalizeItemName(draft);
    setDirty(false);
    if (!trimmed) {
      if (items[0]) {
        onChange({ kind: 'existing', itemId: items[0].itemId });
      } else {
        onChange({ kind: 'new', name: '' });
      }
      return;
    }
    const exact = findExactItemMatch(items, trimmed);
    if (exact) {
      onChange({ kind: 'existing', itemId: exact.itemId });
    } else {
      onChange({ kind: 'new', name: trimmed });
    }
  }, [dirty, draft, items, onChange]);

  const pickExisting = (item: StockItem) => {
    setDirty(false);
    setDraft(item.name);
    setOpen(false);
    onChange({ kind: 'existing', itemId: item.itemId });
  };

  const pickNew = (rawName: string) => {
    const clean = normalizeItemName(rawName);
    if (!clean) return;
    setDirty(false);
    setDraft(clean);
    setOpen(false);
    onChange({ kind: 'new', name: clean });
  };

  useLayoutEffect(() => {
    if (!open) return;
    measure();
    const onPointer = (e: PointerEvent) => {
      const target = e.target as Node;
      if (!wrapRef.current?.contains(target) && !menuRef.current?.contains(target)) {
        commitDraftAndClose();
      }
    };
    window.addEventListener('resize', measure);
    window.addEventListener('scroll', measure, true);
    document.addEventListener('pointerdown', onPointer);
    return () => {
      window.removeEventListener('resize', measure);
      window.removeEventListener('scroll', measure, true);
      document.removeEventListener('pointerdown', onPointer);
    };
  }, [open, measure, commitDraftAndClose]);

  const optionId = (index: number) => `${listId}-opt-${index}`;

  useEffect(() => {
    if (open && active >= 0) {
      document.getElementById(optionId(active))?.scrollIntoView({ block: 'nearest' });
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open, active]);

  const handleInputChange = (e: React.ChangeEvent<HTMLInputElement>) => {
    const nextText = e.target.value;
    setDraft(nextText);
    setDirty(true);
    setActive(0);
    if (!open && items.length > 0) {
      measure();
      setOpen(true);
    }
    // Only update parent live when already creating a new item (or farm has no items yet).
    // When searching existing items, wait for explicit selection/Enter/blur so the form never flickers mid-keystroke.
    if (items.length === 0 || selection.kind === 'new') {
      const clean = normalizeItemName(nextText);
      const exact = findExactItemMatch(items, clean);
      if (exact) {
        onChange({ kind: 'existing', itemId: exact.itemId });
      } else {
        onChange({ kind: 'new', name: clean });
      }
    }
  };

  const handleKeyDown = (e: React.KeyboardEvent<HTMLInputElement>) => {
    if (disabled) return;
    if (e.key === 'ArrowDown') {
      e.preventDefault();
      if (!open) {
        openMenu();
        return;
      }
      if (totalOptions > 0) setActive((prev) => (prev + 1) % totalOptions);
      return;
    }
    if (e.key === 'ArrowUp') {
      e.preventDefault();
      if (!open) {
        openMenu();
        return;
      }
      if (totalOptions > 0) setActive((prev) => (prev - 1 + totalOptions) % totalOptions);
      return;
    }
    if (e.key === 'Escape' && open) {
      e.preventDefault();
      e.stopPropagation();
      setDirty(false);
      setDraft(externalText);
      setOpen(false);
      return;
    }
    if (e.key === 'Enter' && open && totalOptions > 0) {
      e.preventDefault();
      if (active < filtered.length) {
        pickExisting(filtered[active]);
      } else if (offerCreate) {
        pickNew(inputValue);
      }
    }
  };

  const handleClear = () => {
    if (disabled) return;
    setDraft('');
    setDirty(true);
    setActive(0);
    if (items.length === 0 || selection.kind === 'new') {
      onChange({ kind: 'new', name: '' });
    }
    if (items.length > 0) openMenu();
    inputRef.current?.focus();
  };

  const feedLabel = t`Thức ăn`;
  const medLabel = t`Thuốc, vắc-xin`;
  const showMenu = open && !disabled && (items.length > 0 || offerCreate);

  return (
    <div ref={wrapRef} className="relative">
      <div
        className={`flex h-10 w-full items-center gap-1.5 rounded-xl border bg-surface px-3 text-sm text-ink transition-[border-color,box-shadow] duration-150 ${
          disabled
            ? 'cursor-not-allowed border-line bg-surface-sunken/70 text-ink-muted'
            : open
              ? 'border-focus ring-2 ring-focus/25'
              : 'border-line-strong hover:border-[color-mix(in_srgb,var(--color-ink)_28%,var(--color-line-strong))] focus-within:border-focus focus-within:ring-2 focus-within:ring-focus/25'
        } dark:border-white/20 dark:bg-white/10 dark:text-white`}
      >
        <input
          ref={inputRef}
          id={id}
          type="text"
          role="combobox"
          autoComplete="off"
          maxLength={150}
          disabled={disabled}
          aria-expanded={showMenu}
          aria-controls={showMenu ? listId : undefined}
          aria-autocomplete="list"
          aria-activedescendant={showMenu && totalOptions > 0 ? optionId(active) : undefined}
          value={inputValue}
          onChange={handleInputChange}
          onClick={() => {
            if (!open && items.length > 0) openMenu();
          }}
          onBlur={(e) => {
            if (!wrapRef.current?.contains(e.relatedTarget as Node | null)) {
              commitDraftAndClose();
            }
          }}
          onKeyDown={handleKeyDown}
          placeholder={
            items.length > 0
              ? t`Chọn hoặc nhập tên mặt hàng mới…`
              : t`Nhập tên mặt hàng mới (vd: Cám bò, Vitamin ADE)…`
          }
          className="min-w-0 flex-1 bg-transparent py-1 text-sm font-medium text-ink placeholder:font-normal placeholder:text-ink-subtle focus:outline-none disabled:cursor-not-allowed dark:text-white"
        />
        {!disabled && inputValue !== '' && (
          <button
            type="button"
            tabIndex={-1}
            onClick={handleClear}
            aria-label={t`Xoá để nhập mặt hàng khác`}
            title={t`Xoá để nhập mặt hàng khác`}
            className="inline-flex h-6 w-6 shrink-0 items-center justify-center rounded-full text-ink-subtle transition-colors hover:bg-surface-sunken hover:text-ink focus-visible:outline-none"
          >
            <X className="h-3.5 w-3.5" aria-hidden />
          </button>
        )}
        {!disabled && items.length > 0 && (
          <button
            type="button"
            tabIndex={-1}
            onClick={() => (open ? commitDraftAndClose() : openMenu())}
            aria-label={t`Mở danh sách mặt hàng`}
            className="inline-flex h-6 w-6 shrink-0 items-center justify-center rounded-full text-ink-subtle transition-colors hover:bg-surface-sunken hover:text-ink focus-visible:outline-none"
          >
            <ChevronDown
              className={`h-4 w-4 transition-transform duration-150 ${open ? 'rotate-180' : ''}`}
              aria-hidden
            />
          </button>
        )}
      </div>

      {showMenu &&
        createPortal(
          <div
            ref={menuRef}
            id={listId}
            role="listbox"
            style={place}
            className="fixed z-50 overflow-y-auto rounded-2xl border border-line bg-surface/95 p-1.5 shadow-[0_18px_40px_-14px_rgba(0,0,0,.28)] backdrop-blur-xl dark:border-white/15 dark:bg-[#1a1f1d]/95"
          >
            {filtered.map((opt, idx) => {
              const isSelected = selection.kind === 'existing' && selection.itemId === opt.itemId;
              const isActive = idx === active;
              return (
                <button
                  key={opt.itemId}
                  id={optionId(idx)}
                  type="button"
                  role="option"
                  aria-selected={isSelected}
                  onMouseDown={(e) => e.preventDefault()}
                  onMouseEnter={() => setActive(idx)}
                  onClick={() => pickExisting(opt)}
                  className={`flex w-full items-center gap-2.5 rounded-xl px-3 py-2 text-left transition-colors ${
                    isActive
                      ? 'bg-[color-mix(in_srgb,var(--color-brand)_11%,transparent)] text-ink'
                      : 'text-ink hover:bg-surface-sunken/70'
                  }`}
                >
                  <span className="min-w-0 flex-1">
                    <span className="block truncate text-[13.5px] font-semibold leading-5">
                      {opt.name}
                    </span>
                    <span className="block truncate text-[11.5px] text-ink-muted">
                      {opt.kind === 'FEED' ? feedLabel : medLabel} · {opt.unit}
                    </span>
                  </span>
                  {isSelected && <Check className="h-4 w-4 shrink-0 text-brand" aria-hidden />}
                </button>
              );
            })}

            {offerCreate && (
              <button
                id={optionId(filtered.length)}
                type="button"
                role="option"
                aria-selected={selection.kind === 'new'}
                onMouseDown={(e) => e.preventDefault()}
                onMouseEnter={() => setActive(filtered.length)}
                onClick={() => pickNew(inputValue)}
                className={`flex w-full items-center gap-2.5 rounded-xl px-3 py-2.5 text-left transition-colors ${
                  filtered.length > 0 ? 'mt-1 border-t border-line pt-2.5' : ''
                } ${
                  active === filtered.length
                    ? 'bg-[color-mix(in_srgb,var(--color-brand)_14%,transparent)] text-brand'
                    : 'text-brand hover:bg-[color-mix(in_srgb,var(--color-brand)_10%,transparent)]'
                }`}
              >
                <span className="inline-flex h-6 w-6 shrink-0 items-center justify-center rounded-full bg-[color-mix(in_srgb,var(--color-brand)_16%,transparent)]">
                  <Plus className="h-3.5 w-3.5" strokeWidth={2.5} aria-hidden />
                </span>
                <span className="min-w-0 flex-1">
                  <span className="block truncate text-[13.5px] font-semibold leading-5">
                    {t`Thêm mặt hàng mới: "${cleanDraft}"`}
                  </span>
                  <span className="block text-[11.5px] text-ink-muted">
                    {t`Tạo trong danh mục và nhập kho ngay`}
                  </span>
                </span>
              </button>
            )}

            {!offerCreate && filtered.length === 0 && (
              <p className="m-0 px-3 py-2.5 text-xs text-ink-muted">
                {t`Nhập tên mặt hàng mới để thêm vào kho.`}
              </p>
            )}
          </div>,
          host ?? document.body,
        )}
    </div>
  );
};
