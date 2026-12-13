import { translate } from '@smartcattle/i18n';

/**
 * Pure helpers for the 1-screen "Việc khác" (self-reported extra work) flow.
 * Workers capture 1-3 evidence photos + write a short note, then submit in one tap.
 */

export const OTHER_WORK_MIN_NOTE = 3;
export const OTHER_WORK_MAX_NOTE = 500;
export const OTHER_WORK_DURATION_MINUTES = 15;

export interface OtherWorkValidation {
  valid: boolean;
  missingPhotos: boolean;
  missingNote: boolean;
}

export function validateOtherWork(input: {
  photoCount: number;
  note: string;
}): OtherWorkValidation {
  const missingPhotos = input.photoCount <= 0;
  const missingNote = input.note.trim().length < OTHER_WORK_MIN_NOTE;
  return {
    valid: !missingPhotos && !missingNote,
    missingPhotos,
    missingNote,
  };
}

export function buildOtherWorkTitle(context: { code?: string; barnName?: string }): string {
  return ['Việc khác', context.code?.trim() || context.barnName?.trim()]
    .filter(Boolean)
    .join(' · ');
}

const pad = (n: number) => String(n).padStart(2, '0');

export function formatLocalNow(now = new Date()): string {
  return `${now.getFullYear()}-${pad(now.getMonth() + 1)}-${pad(now.getDate())}T${pad(now.getHours())}:${pad(now.getMinutes())}:${pad(now.getSeconds())}`;
}

export interface OtherWorkCreation {
  key: string;
  doneAt: string;
}

/** The server hashes the entire request, so a retry must keep doneAt together with its key. */
export function otherWorkCreation(
  checkpoint: { creation?: OtherWorkCreation },
  newKey: () => string,
  now?: Date,
): OtherWorkCreation {
  return (checkpoint.creation ??= { key: newKey(), doneAt: formatLocalNow(now) });
}

export type OtherWorkStage =
  | { kind: 'idle' }
  | { kind: 'creating' }
  | { kind: 'uploading'; done: number; total: number }
  | { kind: 'handing-in' };

export function otherWorkStageLabel(stage: OtherWorkStage): string {
  switch (stage.kind) {
    case 'creating':
      return translate(/*i18n*/ { id: 'otherWork.creating', message: 'Đang tạo phiếu…' });
    case 'uploading': {
      const label = translate(/*i18n*/ { id: 'otherWork.uploading', message: 'Đang gửi ảnh' });
      return `${label} ${stage.done}/${stage.total}…`;
    }
    case 'handing-in':
      return translate(/*i18n*/ { id: 'otherWork.submitting', message: 'Đang gửi duyệt…' });
    default:
      return translate(/*i18n*/ { id: 'otherWork.submit', message: 'Gửi duyệt' });
  }
}
