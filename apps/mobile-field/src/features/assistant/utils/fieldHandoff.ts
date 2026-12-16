import type { ScreenContext } from '../../../api/agent.api.ts';
import { readSupplyMeasure } from '../../../lib/supplyMeasure.ts';

/**
 * Pure field-worker assistant routing & context helpers.
 * Workers never write directly to farm logs through AI (bypassing owner review); instead, write/report/request
 * intents route straight into the existing audited workflows with pre-filled parameters.
 */

export interface AssistantScreenContext {
  cattleId?: string | null;
  cattleCode?: string | null;
  barnId?: string | null;
  barnName?: string | null;
  taskId?: string | null;
  taskTitle?: string | null;
}

export interface TodayTaskHint {
  id: string;
  title: string;
  sourceType?: string | null;
  barnName?: string | null;
  status?: string | null;
}

export type HandoffKind = 'TASK' | 'READINGS' | 'SELF_REPORT' | 'FIELD_REQUEST' | 'SCAN';

export const fieldShortcuts = {
  readings: 'Update weight or temperature',
  supplies: 'Request supplies',
  isolation: 'Request isolation',
  transfer: 'Request a barn transfer',
  scan: 'Open skin scan',
} as const;

export interface FieldHandoff {
  kind: HandoffKind;
  pathname: '/task/[id]' | '/readings/[id]' | '/act' | '/ask' | '/scan' | '/herd' | '/home';
  params?: Record<string, string>;
  badge: string;
  title: string;
  description: string;
  ctaLabel: string;
  facts: { label: string; value: string }[];
}

export interface ReadDestination {
  pathname: '/cow/[id]' | '/task/[id]' | '/herd' | '/home' | '/bell';
  params?: Record<string, string>;
}

/** Strips display labels and sends only server-verifiable UUIDs for BOLA checks. */
export function toApiScreenContext(
  ctx: AssistantScreenContext | null | undefined,
): ScreenContext | undefined {
  if (!ctx) return undefined;
  const out: ScreenContext = {};
  if (ctx.cattleId) out.cattleId = ctx.cattleId;
  if (ctx.barnId) out.barnId = ctx.barnId;
  if (ctx.taskId) out.taskId = ctx.taskId;
  return out.cattleId || out.barnId || out.taskId ? out : undefined;
}

// JavaScript's \b is not a word boundary for Vietnamese letters such as ử or ở.
const LOOKUP_PREFIX =
  /^(lịch sử|danh sách|bao nhiêu|mấy con|bò nào|con nào|xem|tra|kiểm tra lịch|tồn kho|lịch|có những|khi nào|ở đâu|làm sao|vì sao|tại sao)(?![\p{L}\p{M}\p{N}_])/iu;
const ACTION_PREFIX = /^(ghi|xin|đề xuất|cập nhật|tự báo|mở)(?![\p{L}\p{M}\p{N}_])/iu;
const QUESTION_ENDING = /\?[?!]*$|(?:^|[\s,])chưa[.!?]*$/iu;

const SKIN_SCAN_INTENT =
  /(mở\s+)?(chụp|quét|nhận diện|sàng lọc|kiểm tra)\s+(da|bệnh da|nổi cục|viêm da|lsd)|bị nổi cục|nghi\s+(viêm da|lsd|nổi cục)/iu;

const ISOLATION_INTENT = /(xin|đề xuất|yêu cầu|báo|cần|muốn)?\s*(cách ly|tách chuồng|tách riêng)/iu;

const MOVE_INTENT =
  /(xin|đề xuất|yêu cầu|báo|cần|muốn)?\s*(chuyển chuồng|điều chuyển|sang chuồng)/iu;

const SUPPLY_INTENT =
  /(hết|thiếu|sắp hết|cạn|xin thêm|cần thêm|nhập thêm|báo hết|yêu cầu)\s+(cám|thức ăn|thuốc|vắc[- ]?xin|vật tư|rơm|cỏ)/iu;

// Seed only unmistakable item names in short requests, not partial names from richer prompts.
const SUPPLY_NAME_REQUEST =
  /^(?:xin|cần|nhập)\s+thêm\s+(?:(?<quantity>-?\d+(?:[.,]\d+)?)\s*(?<unit>bao|kg|ký|tấn|bó|chai|lọ|hộp|liều)\s+)?(?<name>cám(?:\s+(?:viên|hỗn hợp))?|thức ăn|thuốc|vắc[- ]?xin|rơm|cỏ)(?:\s+(?:được không|nhé|ạ))?[.!?]*$/iu;

const READINGS_INTENT =
  /(ghi\s*(nhận\s*)?cân|cập nhật\s*(cân|thông số|nhiệt)|đã cân|cân bò|đo nhiệt|ghi nhiệt|báo\s*(cân|sốt|nhiệt))|^(?:please\s+)?(?:update|record|log)\s+(?:the\s+)?(?:weight|temperature)\b/iu;

// Explicit tags must agree with the animal on screen. Never infer an ID from the tag.
function differentAnimal(text: string, current?: string | null) {
  if (!current) return false;
  const tags = text.match(
    /(?<![\p{L}\p{N}])(?:(?=[A-Z0-9_-]*\d)[A-Z][A-Z0-9]*(?:[-_][A-Z0-9]+)*|(?:bò|cow|animal|tag)\s+\d+(?!\s*(?:kg|ký|°|độ|lbs?)\b))(?![\p{L}\p{N}])/giu,
  );
  return tags?.some(
    (tag) =>
      tag.replace(/^(?:bò|cow|animal|tag)\s+/iu, '').toUpperCase() !== current?.toUpperCase(),
  );
}

const WORK_RECORD_INTENT =
  /(ghi\s*(nhận\s*)?(cho ăn|tiêm|chăm sóc|tắm|dọn|vệ sinh)|đã\s+(cho ăn|tiêm|tắm|dọn|vệ sinh|chăm sóc)|tự báo|báo việc)/iu;

function extractMeasurement(text: string): { weight?: string; temp?: string } {
  const weightMatch = text.match(/(\d{2,4}(?:[.,]\d+)?)\s*(?:kg|ký|ki)/iu);
  const tempMatch = text.match(/(\d{2}(?:[.,]\d)?)\s*(?:°\s*c|độ)/iu);
  return {
    weight: weightMatch ? `${weightMatch[1].replace(',', '.')} kg` : undefined,
    temp: tempMatch ? `${tempMatch[1].replace(',', '.')} °C` : undefined,
  };
}

function isOpenTask(t: TodayTaskHint): boolean {
  return t.status !== 'COMPLETED' && t.status !== 'CANCELLED';
}

function matchTodayTask(
  text: string,
  openTasks: readonly TodayTaskHint[],
): TodayTaskHint | 'AMBIGUOUS' | null {
  const active = openTasks.filter(isOpenTask);
  if (active.length === 0) return null;
  const lower = text.toLowerCase();
  const wantsFeed = /cho ăn|cám|thức ăn/.test(lower);
  const wantsVacc = /tiêm|vắc[- ]?xin/.test(lower);
  const wantsCare = /chăm sóc|tắm|dọn|vệ sinh/.test(lower);

  const matches = active.filter((t) => {
    const src = (t.sourceType ?? '').toUpperCase();
    const title = t.title.toLowerCase();
    if (wantsFeed) return src.includes('FEED') || title.includes('cho ăn');
    if (wantsVacc) return src.includes('VACC') || title.includes('tiêm');
    if (wantsCare) return src.includes('CARE') || /tắm|dọn|vệ sinh|chăm/.test(title);
    return false;
  });
  return matches.length > 1 ? 'AMBIGUOUS' : (matches[0] ?? null);
}

/**
 * Classifies worker action/write/request/scan prompts into an audited mobile screen handoff.
 * Returns null for normal read/lookup/advice questions so they flow to the server AI agent.
 */
export function planFieldHandoff(
  rawText: string,
  context?: AssistantScreenContext | null,
  openTasks: readonly TodayTaskHint[] = [],
  locale = 'vi',
): FieldHandoff | null {
  const en = locale === 'en';
  const notSubmitted = en ? 'Not submitted' : 'Chưa gửi';
  const text = rawText.trim().normalize('NFC');
  const command = text.toLowerCase();
  if (!text) return null;
  if (
    /(?:^|\s)(?:đừng|không cần|không muốn|khỏi|hủy|huỷ|do not|don['’]t|never mind|cancel|no need)(?![\p{L}\p{N}])/iu.test(
      text,
    )
  )
    return null;

  // "Đã ... chưa" asks for status; "Xin ... được không?" still asks to open a workflow.
  if (LOOKUP_PREFIX.test(text) || (QUESTION_ENDING.test(text) && !ACTION_PREFIX.test(text))) {
    return null;
  }

  const isolation =
    /^(?:please\s+)?(?:request isolation|isolate)\b/iu.test(text) || ISOLATION_INTENT.test(text);
  const transfer =
    /^(?:please\s+)?request (?:a )?barn transfer\b/iu.test(text) || MOVE_INTENT.test(text);
  if (
    (isolation || transfer || READINGS_INTENT.test(text) || SKIN_SCAN_INTENT.test(text)) &&
    differentAnimal(text, context?.cattleCode)
  ) {
    return {
      kind:
        isolation || transfer ? 'FIELD_REQUEST' : READINGS_INTENT.test(text) ? 'READINGS' : 'SCAN',
      pathname: '/herd',
      badge: notSubmitted,
      title: en ? 'Choose the animal' : 'Chọn bò cần thao tác',
      description: en
        ? 'Open the requested ear tag in Cattle before continuing.'
        : 'Mở đúng mã thẻ tai trong danh sách bò rồi tiếp tục.',
      ctaLabel: en ? 'Choose an animal' : 'Chọn bò',
      facts: [],
    };
  }
  const baseFacts: { label: string; value: string }[] = [];
  if (context?.cattleCode)
    baseFacts.push({ label: en ? 'Cattle' : 'Bò', value: context.cattleCode });
  if (context?.barnName) baseFacts.push({ label: en ? 'Barn' : 'Chuồng', value: context.barnName });

  // 1. Skin disease screening -> existing Nhận diện AI tab
  if (command === fieldShortcuts.scan.toLowerCase() || SKIN_SCAN_INTENT.test(text)) {
    return {
      kind: 'SCAN',
      pathname: '/scan',
      badge: en ? 'AI Vision' : 'Nhận diện AI',
      title: en ? 'Check for skin changes' : 'Mở tab Nhận diện bệnh da',
      description: en
        ? 'Take a photo of the skin to screen for signs of lumpy skin disease. Submit a health report if needed.'
        : 'Chụp ảnh vùng da bò để sàng lọc sơ bộ LSD và chuyển sang báo cáo sức khoẻ nếu cần.',
      ctaLabel: en ? 'Open AI Vision' : 'Mở Nhận diện AI',
      facts: baseFacts,
    };
  }

  // 2. Field requests (Isolation / Move / Supply) -> AskScreen (owner approval queue)
  if ((isolation || transfer) && !context?.cattleId) {
    return {
      kind: 'FIELD_REQUEST',
      pathname: '/herd',
      badge: notSubmitted,
      title: en ? 'Choose an animal first' : 'Chọn bò trước khi gửi yêu cầu',
      description: en
        ? 'Scan an ear tag here or open an animal in Cattle, then request isolation or a transfer.'
        : 'Quét thẻ tai ở đây hoặc chọn bò trong danh sách rồi yêu cầu cách ly hoặc chuyển chuồng.',
      ctaLabel: en ? 'Choose an animal' : 'Chọn bò',
      facts: baseFacts,
    };
  }
  if (isolation) {
    const params: Record<string, string> = { type: 'ISOLATION' };
    if (context?.cattleId) params.cattleId = context.cattleId;
    if (context?.cattleCode) params.code = context.cattleCode;
    if (context?.barnId) params.fromBarnId = context.barnId;
    if (context?.barnName) params.fromBarnName = context.barnName;
    return {
      kind: 'FIELD_REQUEST',
      pathname: '/ask',
      params,
      badge: notSubmitted,
      title: en ? 'Request isolation' : 'Gửi yêu cầu cách ly',
      description: en
        ? 'Fill out an isolation request for the farm owner to review.'
        : 'Tạo phiếu yêu cầu cách ly gửi thẳng lên hàng đợi duyệt của chủ trang trại.',
      ctaLabel: en ? 'Open isolation form' : 'Mở phiếu cách ly',
      facts: [
        ...baseFacts,
        { label: en ? 'Request type' : 'Loại yêu cầu', value: en ? 'Isolation' : 'Cách ly' },
      ],
    };
  }

  if (transfer) {
    const params: Record<string, string> = { type: 'CATTLE_MOVE' };
    if (context?.cattleId) params.cattleId = context.cattleId;
    if (context?.cattleCode) params.code = context.cattleCode;
    if (context?.barnId) params.fromBarnId = context.barnId;
    if (context?.barnName) params.fromBarnName = context.barnName;
    return {
      kind: 'FIELD_REQUEST',
      pathname: '/ask',
      params,
      badge: notSubmitted,
      title: en ? 'Request a barn transfer' : 'Gửi yêu cầu chuyển chuồng',
      description: en
        ? 'Ask the farm owner to approve the transfer before moving the animal.'
        : 'Gửi đề xuất điều chuyển bò để chủ trang trại xác nhận và cập nhật sổ chuồng.',
      ctaLabel: en ? 'Open transfer form' : 'Mở phiếu chuyển chuồng',
      facts: [
        ...baseFacts,
        {
          label: en ? 'Request type' : 'Loại yêu cầu',
          value: en ? 'Barn transfer' : 'Chuyển chuồng',
        },
      ],
    };
  }

  const supplied = SUPPLY_NAME_REQUEST.exec(text)?.groups;
  if (supplied || command === fieldShortcuts.supplies.toLowerCase() || SUPPLY_INTENT.test(text)) {
    const params: Record<string, string> = { type: 'SUPPLY' };
    const supplyName = supplied?.name?.replace(/\s+/g, ' ');
    if (supplyName) params.supplyName = supplyName;
    const measure = readSupplyMeasure(supplied?.quantity, supplied?.unit);
    if (measure) {
      params.supplyQuantity = measure.quantity;
      params.supplyUnit = measure.unit;
    }
    if (context?.barnId) params.fromBarnId = context.barnId;
    if (context?.barnName) params.fromBarnName = context.barnName;
    const supplyFact = supplyName
      ? {
          label: en ? 'Supplies' : 'Vật tư',
          value: measure ? `${measure.quantity} ${measure.unit} ${supplyName}` : supplyName,
        }
      : {
          label: en ? 'Request type' : 'Loại yêu cầu',
          value: en ? 'Supply request' : 'Cấp vật tư',
        };
    return {
      kind: 'FIELD_REQUEST',
      pathname: '/ask',
      params,
      badge: notSubmitted,
      title: en ? 'Request supplies or feed' : 'Xin vật tư / thức ăn',
      description: en
        ? 'Tell the farm owner which supplies you need and how much.'
        : 'Báo thiếu cám, thuốc hoặc vật tư lên cổng chủ trang trại để duyệt cấp bổ sung.',
      ctaLabel: en ? 'Open supply form' : 'Mở phiếu vật tư',
      facts: [...baseFacts, supplyFact],
    };
  }

  // 3. Weight & Temperature readings -> ReadingsScreen (owner-reviewed measurements)
  if (command === fieldShortcuts.readings.toLowerCase() || READINGS_INTENT.test(text)) {
    const m = extractMeasurement(text);
    const facts = [...baseFacts];
    if (m.weight) facts.push({ label: en ? 'Weight' : 'Cân nặng ghi chú', value: m.weight });
    if (m.temp) facts.push({ label: en ? 'Temperature' : 'Nhiệt độ ghi chú', value: m.temp });
    if (context?.cattleId) {
      const params: Record<string, string> = {
        id: context.cattleId,
        code: context.cattleCode ?? '',
      };
      if (context.barnName) params.barn = context.barnName;
      return {
        kind: 'READINGS',
        pathname: '/readings/[id]',
        params,
        badge: notSubmitted,
        title: `${en ? 'Update readings' : 'Cập nhật thông số'}${context.cattleCode ? ` · ${context.cattleCode}` : ''}`,
        description: en
          ? 'Submit the weight and temperature for the farm owner to review.'
          : 'Cân nặng và nhiệt độ từ nhân viên cần gửi qua màn Cập nhật thông số để chủ trại duyệt.',
        ctaLabel: en ? 'Update readings' : 'Mở Cập nhật thông số',
        facts,
      };
    }
    return {
      kind: 'READINGS',
      pathname: '/herd',
      badge: notSubmitted,
      title: en ? 'Update weight or temperature' : 'Cập nhật cân nặng / nhiệt độ',
      description: en
        ? 'Scan an ear tag here or select an animal in Cattle to record its measurements.'
        : 'Quét thẻ tai ngay trong khung chat hoặc chọn con bò trong tab Bò để gửi thông số chờ chủ trại duyệt.',
      ctaLabel: en ? 'Choose an animal' : 'Mở tab Bò để chọn con',
      facts,
    };
  }

  // 4. Operational work logs -> today's assigned work, or audited SelfReport (/act) if none match.
  if (WORK_RECORD_INTENT.test(text)) {
    const matched = matchTodayTask(text, openTasks);
    if (matched === 'AMBIGUOUS') {
      return {
        kind: 'TASK',
        pathname: '/home',
        badge: en ? 'Assigned tasks' : 'Việc được giao',
        title: en ? 'Choose the task you completed' : 'Chọn việc đã làm',
        description: en
          ? 'Several tasks match. Choose one before entering the details.'
          : 'Bạn có nhiều việc cùng loại hôm nay. Chọn đúng việc trước khi nhập số liệu.',
        ctaLabel: en ? 'View tasks' : 'Mở danh sách việc',
        facts: [],
      };
    }
    if (matched) {
      const facts = [
        { label: en ? 'Today’s task' : 'Việc hôm nay', value: matched.title },
        ...baseFacts,
      ];
      return {
        kind: 'TASK',
        pathname: '/task/[id]',
        params: { id: matched.id },
        badge: en ? 'Assigned tasks' : 'Việc được giao',
        title: matched.title,
        description: en
          ? 'Open the assigned task and submit the details for review.'
          : 'Hôm nay bạn đang có việc này trong ca. Mở đúng việc để nhập số liệu và nộp minh chứng cho chủ trại duyệt.',
        ctaLabel: en ? 'Open task' : 'Mở việc được giao',
        facts,
      };
    }
    const params: Record<string, string> = {};
    if (context?.cattleId) params.cattleId = context.cattleId;
    if (context?.cattleCode) params.code = context.cattleCode;
    if (context?.barnName) params.barnName = context.barnName;
    return {
      kind: 'SELF_REPORT',
      pathname: '/act',
      params: Object.keys(params).length > 0 ? params : undefined,
      badge: notSubmitted,
      title: en ? 'Report unscheduled work' : 'Tự báo việc ngoài lịch',
      description: en
        ? 'Submit the details and supporting evidence for the farm owner to review.'
        : 'Nhân viên không ghi tắt trực tiếp vào sổ. Mở luồng Tự báo việc để nộp minh chứng chờ chủ trại duyệt.',
      ctaLabel: en ? 'Open work report' : 'Mở Tự báo việc',
      facts: baseFacts,
    };
  }

  return null;
}

const nonEmptyId = (v: unknown) => (typeof v === 'string' && v.trim() ? v.trim() : null);

/** Maps a READ result row to its interactive mobile screen destination, or null if non-navigable. */
export function readItemLink(
  toolName: string | null | undefined,
  row: Record<string, unknown> | null | undefined,
): ReadDestination | null {
  if (!toolName || !row) return null;
  const id = nonEmptyId(row.id);
  const cattleId = nonEmptyId(row.cattleId);
  switch (toolName) {
    case 'cattle.list':
    case 'cattle.get':
      return id ? { pathname: '/cow/[id]', params: { id } } : null;
    case 'work.list':
    case 'work.get':
      return id ? { pathname: '/task/[id]', params: { id } } : null;
    case 'diagnosis.history':
    case 'health.record.list':
    case 'health.record.get':
    case 'cattle.growth':
      return cattleId ? { pathname: '/cow/[id]', params: { id: cattleId } } : null;
    case 'barn.list':
    case 'barn.get':
      return { pathname: '/herd' };
    case 'field.request.list':
      return readListDestination(toolName);
    default:
      return null;
  }
}

/** Overview destination when a READ list card is capped at 8 rows and more records exist. */
export function readListDestination(toolName: string | null | undefined): ReadDestination | null {
  switch (toolName) {
    case 'cattle.list':
    case 'barn.list':
      return { pathname: '/herd' };
    case 'work.list':
      return { pathname: '/home' };
    case 'field.request.list':
      return { pathname: '/bell', params: { tab: 'requests' } };
    default:
      return null;
  }
}

/**
 * Humanizes raw ISO timestamps returned by server-grounded answers into Vietnamese field display:
 * - Local business date-time "2026-11-30T16:00:00" -> "16:00 · 30/11"
 * - UTC instant "2026-11-30T01:33:53.747Z" -> "30/11/2026"
 * - Standalone ISO date "2026-11-20" -> "20/11/2026"
 */
export function formatAnswerTimestamps(text: string): string {
  if (!text) return text;
  return text
    .replace(
      /\b(\d{4})-(\d{2})-(\d{2})T(\d{2}):(\d{2})(?::\d{2}(?:\.\d+)?)?(Z|[+-]\d{2}:?\d{2})?\b/g,
      (
        _match,
        year: string,
        month: string,
        day: string,
        hour: string,
        minute: string,
        tz?: string,
      ) => (tz ? `${day}/${month}/${year}` : `${hour}:${minute} · ${day}/${month}`),
    )
    .replace(
      /(?<![A-Za-z0-9-])(\d{4})-(\d{2})-(\d{2})(?![A-Za-z0-9-])/g,
      (_match, year: string, month: string, day: string) => `${day}/${month}/${year}`,
    );
}

export type TimelineEntry<
  M extends { id: string; createdAt: string },
  H extends { id: string; createdAt: string },
> =
  | { kind: 'message'; id: string; createdAt: string; item: M }
  | { kind: 'handoff'; id: string; createdAt: string; item: H };

/** Merges server messages and local handoff turns chronologically so interleaved turns never jump out of order. */
export function mergeConversationTimeline<
  M extends { id: string; createdAt: string },
  H extends { id: string; createdAt: string },
>(messages: readonly M[], handoffs: readonly H[]): TimelineEntry<M, H>[] {
  const combined: { entry: TimelineEntry<M, H>; time: number; order: number }[] = [];
  let order = 0;
  for (const m of messages) {
    combined.push({
      entry: { kind: 'message', id: m.id, createdAt: m.createdAt, item: m },
      time: Date.parse(m.createdAt) || 0,
      order: order++,
    });
  }
  for (const h of handoffs) {
    combined.push({
      entry: { kind: 'handoff', id: h.id, createdAt: h.createdAt, item: h },
      time: Date.parse(h.createdAt) || 0,
      order: order++,
    });
  }
  combined.sort((a, b) => (a.time !== b.time ? a.time - b.time : a.order - b.order));
  return combined.map((c) => c.entry);
}
