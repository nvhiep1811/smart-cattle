import { fieldDecimal } from '../../../i18n/fieldNumber.ts';
import { i18n, translate } from '@smartcattle/i18n';
// "Cập nhật thông số": a worker's own readings of one cow (temperature, weight, signs, a skin scan, a note), sent to the
// owner and kept out of the cow's record until accepted.

import type { ReadingsBody, Signal } from '../../../api/readings.api';
import { conditionHealthy } from './condition.ts';
import type { Pin, Side } from './skinSet.ts';
import { readKg, readTemp } from './report.ts';

export interface ReadingsDraft {
  cattleId: string;
  tempText: string;
  kgText: string;
  /** Khoẻ ticked (never with a sign: see condition.ts). */
  well: boolean;
  /** The server saw signs of illness in these readings (its triage has signals): they are the condition, no Khoẻ. */
  flagged?: boolean;
  /** Picked sign codes, and signs the worker typed that the farm's list does not have. */
  signs: string[];
  extra: string[];
  note: string;
  /** The skin set as it goes (skinSet.ts): ready when whole and kept by the server. */
  skin: {
    ready: boolean;
    sidePhotoIds: string[];
    closeUps: { previewId: string; side: Side | null; pin: Pin | null }[];
  };
  /** The returned work these readings are sent again for. */
  taskId?: string | null;
  /** The work of some cows or a lot these readings are the cow's of. */
  forTaskId?: string | null;
}

/** A part of the full check still missing: temperature, weight, the skin set, Khoẻ or a sign. */
export type Missing = 'temp' | 'kg' | 'skin' | 'condition';

/**
 * The body for POST /work-tasks/readings, a full check of the cow (V197): temperature, weight, the skin set (four
 * sides, two close-ups pinned on them, V200) and the condition (Khoẻ or a sign). Else why it cannot be sent: a number a cow cannot have, or the parts
 * still missing, in the form's order.
 */
export function readingsBody(
  d: ReadingsDraft,
): { body: ReadingsBody } | { error: 'temp' | 'kg' } | { missing: Missing[] } {
  const temp = readTemp(d.tempText);
  const kg = readKg(d.kgText);
  if (temp === undefined) return { error: 'temp' };
  if (kg === undefined) return { error: 'kg' };
  const body = bodyOf(d, temp, kg);
  const missing: Missing[] = [];
  if (temp == null) missing.push('temp');
  if (kg == null) missing.push('kg');
  if (!d.skin.ready) missing.push('skin');
  if (!d.flagged && body.healthy == null && body.signs.length === 0 && body.otherSigns.length === 0)
    missing.push('condition');
  return missing.length ? { missing } : { body };
}

function bodyOf(d: ReadingsDraft, temp: number | null, kg: number | null): ReadingsBody {
  const otherSigns = d.extra.map((s) => s.trim()).filter(Boolean);
  return {
    cattleId: d.cattleId,
    temperature: temp == null ? null : Math.round(temp * 10) / 10,
    weightKg: kg == null ? null : Math.round(kg * 100) / 100,
    healthy: d.flagged
      ? null
      : conditionHealthy({ well: d.well, signs: d.signs, extra: otherSigns }),
    signs: d.signs,
    otherSigns,
    note: d.note.trim() || null,
    closeUps: d.skin.closeUps.map((c) =>
      c.side && c.pin
        ? { previewId: c.previewId, side: c.side, pinX: c.pin.x, pinY: c.pin.y }
        : { previewId: c.previewId },
    ),
    sidePhotoIds: d.skin.sidePhotoIds,
    taskId: d.taskId ?? null,
    forTaskId: d.forTaskId ?? null,
  };
}

/**
 * What the server is asked to judge while the worker types: the readings that make sense so far. A number out of
 * range (a typo, 45 °C) is left out until fixed, so the signs and the weight still turn the form red. Null when there
 * is nothing to judge.
 */
export function triageBody(d: ReadingsDraft): ReadingsBody | null {
  const temp = readTemp(d.tempText) ?? null;
  const kg = readKg(d.kgText) ?? null;
  const body = bodyOf(d, temp, kg);
  const nothing =
    temp == null &&
    kg == null &&
    body.healthy == null &&
    body.signs.length === 0 &&
    body.otherSigns.length === 0 &&
    body.closeUps.length === 0;
  return nothing ? null : body;
}

/** Kg gained (or lost) since the last weigh-in, when both are known. */
export function weightChange(kg: number | null, last: number | null): number | null {
  return kg == null || last == null ? null : Math.round((kg - last) * 10) / 10;
}

/** A fever (from 39.5 °C) or a skin the AI suspects of LSD: the owner is rung, and the worker may report it now. */
export function looksSick(temp: number | null, scanLabel: 'LSD' | 'HEALTHY' | null): boolean {
  return (temp != null && temp >= 39.5) || scanLabel === 'LSD';
}

const comma = (v: string) => fieldDecimal(v);

/**
 * What the server saw, in the worker's words (the same order the owner reads): the temperature, what was seen, the AI,
 * the weight. "Sốt 40,1 °C · Ủ rũ · AI nghi viêm da 92% · Sụt 12,5 kg".
 */
export function signalWords(
  signals: Signal[],
  signLabel: (code: string) => string,
  typed: string[],
): string {
  const temp: string[] = [];
  const seen: string[] = [];
  const rest: string[] = [];
  for (const s of signals) {
    if (s.key === 'FEVER')
      temp.push(
        i18n.locale === 'en'
          ? `${Number(s.value) >= 40 ? 'High fever' : 'Fever'} ${comma(s.value)} °C`
          : `${Number(s.value) >= 40 ? 'Sốt cao' : 'Sốt'} ${comma(s.value)} °C`,
      );
    else if (s.key === 'SIGN') seen.push(signLabel(s.value));
    else if (s.key === 'OTHER_SIGN') seen.push(...typed);
    else if (s.key === 'AI')
      rest.push(
        s.strength === 'STRONG'
          ? i18n.locale === 'en'
            ? `AI suspects skin disease: ${s.value}%`
            : `AI nghi viêm da ${s.value}%`
          : i18n.locale === 'en'
            ? `Uncertain AI result: ${s.value}%`
            : `AI hơi nghi ${s.value}%`,
      );
    else if (s.key === 'WEIGHT_DROP')
      rest.push(i18n.locale === 'en' ? `Lost ${comma(s.value)} kg` : `Sụt ${comma(s.value)} kg`);
  }
  return [...temp, ...(seen.length ? [seen.join(', ')] : []), ...rest].join(' · ');
}

/** Maps a failed POST /work-tasks/readings error to an accurate Vietnamese worker message. */
export function readingsSubmitError(error: unknown): string {
  const status =
    typeof error === 'object' &&
    error !== null &&
    'status' in error &&
    typeof error.status === 'number'
      ? error.status
      : null;
  const message =
    typeof error === 'object' &&
    error !== null &&
    'message' in error &&
    typeof error.message === 'string'
      ? error.message
      : '';
  if (status === 400)
    return translate(
      /*i18n*/ {
        id: 'field.readings.invalid',
        message: 'Phiếu chưa hợp lệ. Kiểm tra lại số đo rồi gửi.',
      },
    );
  if (status === 403) {
    if (/diagnosis preview/i.test(message)) {
      return translate(
        /*i18n*/ {
          id: 'field.readings.expired',
          message:
            'Ảnh AI cận da đã hết hạn (quá 15 phút). Chạm vào ảnh cận da để quét lại rồi gửi.',
        },
      );
    }
    return translate(
      /*i18n*/ {
        id: 'field.readings.forbidden',
        message: 'Bạn không có quyền gửi phiếu này hoặc ảnh AI đã hết hạn. Kiểm tra lại rồi gửi.',
      },
    );
  }
  if (status === 404) {
    return translate(
      /*i18n*/ {
        id: 'field.readings.missing',
        message: 'Ảnh chụp không còn trên máy chủ (đã quá hạn). Chạm vào ảnh để gửi lại.',
      },
    );
  }
  if (status === 409) {
    return translate(
      /*i18n*/ {
        id: 'field.readings.conflict',
        message: 'Phiếu này đã được gửi trước đó hoặc chuồng cách ly đã thay đổi. Kiểm tra lại.',
      },
    );
  }
  if (status != null && status >= 500) {
    return translate(
      /*i18n*/ {
        id: 'field.readings.busy',
        message: 'Máy chủ đang bận. Thử gửi lại sau vài giây.',
      },
    );
  }
  return translate(
    /*i18n*/ { id: 'field.readings.fail', message: 'Chưa gửi được. Kiểm tra mạng rồi thử lại.' },
  );
}
