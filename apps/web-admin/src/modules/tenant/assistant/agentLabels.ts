import { i18n } from '@lingui/core';
import { t as tr } from '@lingui/core/macro';
import { agentFieldLabel, agentValueLabel, detectLocale, formatters } from '@smartcattle/i18n';
import type { AgentMessage, AiMode, Proposal } from '@/api/tenant/agent';
import { knownFcrReasonText } from '../reports/reportModel';
import {
  feedingReadFacts,
  herdReadFacts,
  visibleReadPage,
  workReadFacts,
  availableSlot,
  type AvailableSlot,
} from './assistantFeedback';
import {
  busyUntilAnswer,
  dateAnswer,
  datetimeAnswer,
  missingOf,
  parseStartDateTime,
  toDateTimeLocal,
  withAnswer,
  type Missing,
} from './quickAnswers';

export {
  busyUntilAnswer,
  dateAnswer,
  datetimeAnswer,
  missingOf,
  parseStartDateTime,
  toDateTimeLocal,
  withAnswer,
  type Missing,
};

/** Names of the farm's things by id, so a reply never shows a raw uuid. */
export interface Names {
  cattle: Map<string, string>;
  barns: Map<string, string>;
  lots: Map<string, string>;
  people: Map<string, string>;
  feeds: Map<string, string>;
  feedUnits: Map<string, string>;
}

/** What each read tool looked up, as the line above its answer. */
const READ_TITLES: Record<string, string> = {
  get 'barn.get'() {
    return tr`Xem chuồng`;
  },
  get 'barn.list'() {
    return tr`Xem các chuồng`;
  },
  get 'care.record.get'() {
    return tr`Xem ghi chăm sóc`;
  },
  get 'care.record.list'() {
    return tr`Xem ghi chăm sóc`;
  },
  get 'care.schedule.get'() {
    return tr`Xem lịch chăm sóc`;
  },
  get 'care.schedule.list'() {
    return tr`Xem lịch chăm sóc`;
  },
  get 'cattle.get'() {
    return tr`Xem hồ sơ bò`;
  },
  get 'health.case.list'() {
    return tr`Xem sổ bệnh`;
  },
  get 'review.queue'() {
    return tr`Xem việc chờ duyệt`;
  },
  get 'field.request.list'() {
    return tr`Xem yêu cầu từ hiện trường`;
  },
  get 'stock.list'() {
    return tr`Xem kho`;
  },
  get 'cattle.growth'() {
    return tr`Xem tăng trọng`;
  },
  get 'cattle.history'() {
    return tr`Xem lịch sử bò`;
  },
  get 'cattle.list'() {
    return tr`Tìm bò`;
  },
  get 'diagnosis.history'() {
    return tr`Xem lịch sử sàng lọc da`;
  },
  get 'expense.get'() {
    return tr`Xem khoản chi`;
  },
  get 'expense.list'() {
    return tr`Xem các khoản chi`;
  },
  get 'fcr.summary'() {
    return tr`Xem hiệu quả thức ăn`;
  },
  get 'fattening.summary'() {
    return tr`Xem tổng hợp lô nuôi`;
  },
  get 'feeding.log.get'() {
    return tr`Xem ghi cho ăn`;
  },
  get 'feeding.log.list'() {
    return tr`Xem ghi cho ăn`;
  },
  get 'feeding.report'() {
    return tr`Xem báo cáo cho ăn`;
  },
  get 'feeding.schedule.get'() {
    return tr`Xem lịch cho ăn`;
  },
  get 'feeding.schedule.list'() {
    return tr`Xem lịch cho ăn`;
  },
  'finance.summary': 'Xem thu chi',
  get 'growth.report'() {
    return tr`Xem báo cáo tăng trọng`;
  },
  get 'health.record.get'() {
    return tr`Xem ca bệnh`;
  },
  get 'health.record.list'() {
    return tr`Xem sổ bệnh`;
  },
  get 'health.report'() {
    return tr`Xem báo cáo sức khoẻ`;
  },
  get 'herd.report'() {
    return tr`Xem báo cáo đàn`;
  },
  get 'notifications.list'() {
    return tr`Xem thông báo`;
  },
  get 'production_batch.get'() {
    return tr`Xem lô nuôi`;
  },
  get 'production_batch.list'() {
    return tr`Xem các lô nuôi`;
  },
  get 'sale.plan.get'() {
    return tr`Xem kế hoạch bán`;
  },
  get 'sale.plan.list'() {
    return tr`Xem kế hoạch bán`;
  },
  get 'sale.transaction.get'() {
    return tr`Xem phiếu bán`;
  },
  get 'sale.transaction.list'() {
    return tr`Xem các phiếu bán`;
  },
  get 'vaccination.record.get'() {
    return tr`Xem ghi tiêm`;
  },
  get 'vaccination.record.list'() {
    return tr`Xem ghi tiêm`;
  },
  get 'vaccination.schedule.get'() {
    return tr`Xem lịch tiêm`;
  },
  get 'vaccination.schedule.list'() {
    return tr`Xem lịch tiêm`;
  },
  get 'work.availability'() {
    return tr`Đối chiếu lịch làm việc`;
  },
  get 'work.assignee.list'() {
    return tr`Người có thể nhận việc`;
  },
  get 'work.get'() {
    return tr`Xem việc`;
  },
  get 'work.list'() {
    return tr`Xem việc`;
  },
};

export const PROPOSAL_TITLES: Record<Proposal['toolName'], string> = {
  get 'care_schedule.create'() {
    return tr`Lịch chăm sóc`;
  },
  get 'work_task.create'() {
    return tr`Giao việc`;
  },
  get 'feeding_schedule.create'() {
    return tr`Lịch cho ăn`;
  },
  get 'vaccination_schedule.create'() {
    return tr`Lịch tiêm phòng`;
  },
  get 'sale_plan.create'() {
    return tr`Kế hoạch bán`;
  },
  get 'care_record.create'() {
    return tr`Ghi chăm sóc`;
  },
  get 'feeding_log.create'() {
    return tr`Ghi cho ăn`;
  },
  get 'vaccination_record.create'() {
    return tr`Ghi tiêm`;
  },
  get 'growth_record.create'() {
    return tr`Ghi cân bò`;
  },
  get 'cattle_movement.create'() {
    return tr`Chuyển chuồng`;
  },
};

/** The verb on the second step and on the button once confirmed. */
export const proposalVerb = (tool: Proposal['toolName']) =>
  tool.endsWith('schedule.create')
    ? tr`Tạo lịch`
    : tool === 'work_task.create'
      ? tr`Giao việc`
      : tool === 'sale_plan.create'
        ? tr`Lập kế hoạch`
        : tool === 'cattle_movement.create'
          ? tr`Chuyển bò`
          : tr`Ghi sổ`;

/** The small line above an assistant turn: what it did or why it stopped. */
export const turnLabel = (m: AgentMessage, proposal: Proposal | null) => {
  if (m.kind === 'CLARIFICATION' && m.toolName === 'assistant.help') return tr`Cách dùng trợ lý`;
  if (proposal?.toolName === 'work_task.create') return tr`Đề xuất giao việc`;
  if (proposal) return tr`Soạn đề xuất ${PROPOSAL_TITLES[proposal.toolName].toLowerCase()}`;
  if (m.kind === 'READ' && m.toolName) return READ_TITLES[m.toolName] ?? tr`Tra cứu dữ liệu trại`;
  if (m.kind === 'ADVICE') return tr`Gợi ý tham khảo`;
  if (m.kind === 'UNSUPPORTED') return tr`Chưa làm được`;
  if (m.kind === 'FAILURE') return tr`Có lỗi`;
  return tr`Cần thêm thông tin`;
};

const pad = (n: number) => String(n).padStart(2, '0');
const weekday = (day: number) => [tr`CN`, tr`T2`, tr`T3`, tr`T4`, tr`T5`, tr`T6`, tr`T7`][day];

/** "T5, 08/10/2026 · 07:30" from a local "2026-10-08T07:30:00" (or a date only). */
export const whenText = (local: string) => {
  const d = new Date(local.length === 10 ? `${local}T00:00:00` : local);
  if (Number.isNaN(d.getTime())) return local;
  const day = `${weekday(d.getDay())}, ${pad(d.getDate())}/${pad(d.getMonth() + 1)}/${d.getFullYear()}`;
  return local.length === 10 ? day : `${day} · ${pad(d.getHours())}:${pad(d.getMinutes())}`;
};

/** "09:20" for an instant. */
export const clockOf = (at: string) => {
  const d = new Date(at);
  return `${pad(d.getHours())}:${pad(d.getMinutes())}`;
};

/** "Hôm nay", "Hôm qua", "Tuần trước", "Cũ hơn" for grouping by local day. */
export const dayGroup = (at: string, now = new Date()) => {
  const start = new Date(now.getFullYear(), now.getMonth(), now.getDate()).getTime();
  const t = new Date(at).getTime();
  if (t >= start) return tr`Hôm nay`;
  if (t >= start - 86_400_000) return tr`Hôm qua`;
  if (t >= start - 7 * 86_400_000) return tr`Tuần trước`;
  return tr`Cũ hơn`;
};
/** The headings in display order, in the language dayGroup() answers in. */
export const dayGroups = () => [tr`Hôm nay`, tr`Hôm qua`, tr`Tuần trước`, tr`Cũ hơn`];

/** "08:42" left until an instant; null once passed. */
export const countdown = (until: string, now: number) => {
  const left = Math.floor((new Date(until).getTime() - now) / 1000);
  return left > 0 ? `${pad(Math.floor(left / 60))}:${pad(left % 60)}` : null;
};

/** Where a proposal stands, as one status for the card, the steps and the activity list. */
export { proposalState, type ProposalState } from './assistantFeedback';

const PRIORITY: Record<string, string> = {
  get LOW() {
    return tr`Thấp`;
  },
  get NORMAL() {
    return tr`Bình thường`;
  },
  HIGH: 'Cao',
  get URGENT() {
    return tr`Gấp`;
  },
};

export interface Row {
  label: string;
  value: string;
  /** Cattle codes shown as tag chips. */
  tags?: string[];
}

type Changes = Record<string, unknown>;
const str = (v: unknown) => (typeof v === 'string' && v ? v : null);

/** The proposal's fields a person checks before confirming, in names not ids. */
export const proposalRows = (p: Proposal, names: Names): Row[] => {
  const c = p.proposedChanges as Changes;
  const rows: Row[] = [];
  const add = (label: string, value: string | null | undefined) => {
    if (value) rows.push({ label, value });
  };
  const cow = (id: unknown) =>
    str(id) ? (names.cattle.get(id as string) ?? tr`Bò trong trại`) : null;
  const cattleIds = Array.isArray(c.cattleIds) ? (c.cattleIds as string[]) : [];
  const codes = [
    ...cattleIds.map((id) => names.cattle.get(id) ?? '?'),
    ...(str(c.cattleCode)
      ? [c.cattleCode as string]
      : str(c.cattleId)
        ? [cow(c.cattleId) as string]
        : []),
  ];
  if (codes.length) rows.push({ label: tr`Bò`, value: codes.join(', '), tags: codes });
  if (str(c.barnId)) add(tr`Chuồng`, names.barns.get(c.barnId as string) ?? tr`Chuồng trong trại`);
  if (str(c.productionBatchId))
    add(tr`Lô`, names.lots.get(c.productionBatchId as string) ?? tr`Lô trong trại`);
  if (str(c.toBarnId)) {
    const from = str(c.fromBarnId) ? names.barns.get(c.fromBarnId as string) : null;
    add(
      tr`Chuyển`,
      `${from ? `${from} → ` : ''}${names.barns.get(c.toBarnId as string) ?? tr`chuồng mới`}`,
    );
  }
  add(tr`Việc`, str(c.taskContent) ?? str(c.title) ?? str(c.content) ?? str(c.name));
  add(tr`Vắc-xin`, str(c.vaccineName));
  add(tr`Phòng bệnh`, str(c.preventedDisease));
  add(tr`Liều`, str(c.plannedDosage) ?? str(c.dosage));
  const feedId = str(c.feedTypeId);
  if (feedId) add(tr`Thức ăn`, names.feeds.get(feedId) ?? tr`Thức ăn trong kho`);
  const amount = typeof c.plannedQuantity === 'number' ? c.plannedQuantity : c.actualQuantity;
  if (typeof amount === 'number') {
    add(
      typeof c.plannedQuantity === 'number' ? tr`Mỗi lần` : tr`Đã cho`,
      amount.toLocaleString(i18n.locale, { maximumFractionDigits: 20 }),
    );
    add(
      tr`Đơn vị hiện tại`,
      (feedId && names.feedUnits.get(feedId)) || tr`Chưa xác minh được đơn vị`,
    );
  }
  if (c.frequency === 'ONCE') add(tr`Tần suất`, tr`Một lần`);
  if (c.frequency === 'DAILY') add(tr`Tần suất`, tr`Hằng ngày`);
  if (typeof c.weightKg === 'number') add(tr`Cân nặng`, `${c.weightKg} kg`);
  add(tr`Kết quả`, str(c.result));
  add(tr`Lý do`, str(c.reason));

  const at =
    str(c.scheduledAt) ??
    str(c.performedAt) ??
    str(c.fedAt) ??
    str(c.vaccinatedAt) ??
    str(c.measuredAt) ??
    str(c.movedAt);
  if (at) add(p.toolName === 'work_task.create' ? tr`Bắt đầu` : tr`Ngày giờ`, whenText(at));
  else if (str(c.scheduledDate))
    add(
      tr`Ngày giờ`,
      `${whenText(c.scheduledDate as string)}${str(c.scheduledTime) ? ` · ${c.scheduledTime}` : ''}`,
    );
  else if (str(c.startDate))
    add(
      tr`Thời gian`,
      `${whenText(c.startDate as string)} → ${whenText(c.endDate as string)}${str(c.scheduledTime) ? ` · ${c.scheduledTime}` : ''}`,
    );
  else if (str(c.expectedSaleDate)) add(tr`Ngày bán`, whenText(c.expectedSaleDate as string));
  const plannedFinish = p.toolName === 'work_task.create' ? str(c.busyUntil) : null;
  if (plannedFinish) add(tr`Ngày giờ kết thúc dự kiến`, whenText(plannedFinish));
  if (str(c.dueAt)) add(tr`Hạn`, whenText(c.dueAt as string));
  if (typeof c.durationMinutes === 'number') add(tr`Làm trong`, tr`${c.durationMinutes} phút`);
  if (str(c.assignedMembershipId))
    add(tr`Người làm`, names.people.get(c.assignedMembershipId as string) ?? tr`Thành viên trại`);
  if (str(c.priority) && c.priority !== 'NORMAL') add(tr`Ưu tiên`, PRIORITY[c.priority as string]);
  add(tr`Ghi chú`, str(c.note) ?? str(c.description));
  return rows;
};

/** The proposal's short headline: "Lịch tiêm phòng · 3 con". */
export const proposalHeadline = (p: Proposal, names: Names) => {
  const c = p.proposedChanges as Changes;
  const many = Array.isArray(c.cattleIds) ? c.cattleIds.length : 0;
  const title = PROPOSAL_TITLES[p.toolName];
  if (many > 1) return `${title} · ${tr`${many} con`}`;
  const one =
    str(c.cattleCode) ?? (str(c.cattleId) ? names.cattle.get(c.cattleId as string) : null);
  if (one) return `${title} · ${one}`;
  const barn = str(c.barnId) ? names.barns.get(c.barnId as string) : null;
  if (barn) return `${title} · ${barn}`;
  const who = str(c.assignedMembershipId)
    ? names.people.get(c.assignedMembershipId as string)
    : null;
  return who ? `${title} · ${who}` : title;
};

/* ----- Read answers: the tool's own result, shown as a short list or a few facts. ----- */

const FIELD_LABELS: Record<string, string> = {
  get activeCattleCount() {
    return tr`Đang nuôi`;
  },
  get soldCattleCount() {
    return tr`Đã bán`;
  },
  get exitedCattleCount() {
    return tr`Đã kết thúc nuôi`;
  },
  get totalCattleCount() {
    return tr`Tổng hồ sơ bò`;
  },
  get cattleCode() {
    return tr`Mã bò`;
  },
  get cattleCodes() {
    return tr`Bò`;
  },
  get severity() {
    return tr`Mức độ`;
  },
  get barnName() {
    return tr`Chuồng`;
  },
  get isolated() {
    return tr`Cách ly`;
  },
  get contagious() {
    return tr`Bệnh lây`;
  },
  get planName() {
    return tr`Phác đồ`;
  },
  get lastTemperature() {
    return tr`Nhiệt độ gần nhất`;
  },
  get openedAt() {
    return tr`Mở ca`;
  },
  get assigneeName() {
    return tr`Người làm`;
  },
  get handedInAt() {
    return tr`Nộp lúc`;
  },
  get suspect() {
    return tr`Nghi vấn`;
  },
  get urgency() {
    return tr`Mức gấp`;
  },
  get requesterName() {
    return tr`Người gửi`;
  },
  get toBarnName() {
    return tr`Chuyển tới`;
  },
  get supplyName() {
    return tr`Vật tư`;
  },
  get itemName() {
    return tr`Mặt hàng`;
  },
  get onHandQuantity() {
    return tr`Còn trong kho`;
  },
  get lowStock() {
    return tr`Sắp thiếu`;
  },
  get code() {
    return tr`Mã`;
  },
  get name() {
    return tr`Tên`;
  },
  get breed() {
    return tr`Giống`;
  },
  get sex() {
    return tr`Giới tính`;
  },
  get status() {
    return tr`Trạng thái`;
  },
  get capacity() {
    return tr`Sức chứa`;
  },
  get occupancy() {
    return tr`Đang nuôi`;
  },
  get birthDate() {
    return tr`Ngày sinh`;
  },
  get entryDate() {
    return tr`Ngày nhập`;
  },
  get initialWeightKg() {
    return tr`Cân lúc nhập`;
  },
  get currentWeightKg() {
    return tr`Cân hiện tại`;
  },
  get weightKg() {
    return tr`Cân nặng`;
  },
  get initialHealthStatus() {
    return tr`Sức khoẻ lúc nhập`;
  },
  get healthStatus() {
    return tr`Sức khoẻ`;
  },
  get barnId() {
    return tr`Chuồng`;
  },
  get productionBatchId() {
    return tr`Lô`;
  },
  get source() {
    return tr`Nguồn`;
  },
  get note() {
    return tr`Ghi chú`;
  },
  get title() {
    return tr`Việc`;
  },
  get taskContent() {
    return tr`Việc`;
  },
  get scheduledAt() {
    return tr`Lúc`;
  },
  get dueAt() {
    return tr`Hạn`;
  },
  get priority() {
    return tr`Ưu tiên`;
  },
  get vaccineName() {
    return tr`Vắc-xin`;
  },
  get scheduledDate() {
    return tr`Ngày`;
  },
  get diagnosis() {
    return tr`Chẩn đoán`;
  },
  get symptoms() {
    return tr`Triệu chứng`;
  },
  get amount() {
    return tr`Số tiền`;
  },
  get totalAmount() {
    return tr`Tổng tiền`;
  },
  get quantity() {
    return tr`Số lượng`;
  },
  get plannedQuantity() {
    return tr`Kế hoạch`;
  },
  get actualQuantity() {
    return tr`Thực tế`;
  },
  get expectedSaleDate() {
    return tr`Ngày bán`;
  },
  get purchasePrice() {
    return tr`Giá mua`;
  },
};
const ENUMS: Record<string, string> = Object.defineProperties(
  {
    get ACTIVE() {
      return tr`Đang dùng`;
    },
    get INACTIVE() {
      return tr`Ngưng`;
    },
    get MALE() {
      return tr`Đực`;
    },
    get FEMALE() {
      return tr`Cái`;
    },
    get HEALTHY() {
      return tr`Khoẻ`;
    },
    get SICK() {
      return tr`Ốm`;
    },
    get PENDING() {
      return tr`Đang chờ`;
    },
    get SUSPECTED() {
      return tr`Nghi bệnh`;
    },
    get MONITORING() {
      return tr`Theo dõi`;
    },
    get TREATING() {
      return tr`Đang điều trị`;
    },
    get REVIEW() {
      return tr`Chờ đánh giá`;
    },
    get MILD() {
      return tr`Nhẹ`;
    },
    get MODERATE() {
      return tr`Vừa`;
    },
    get SEVERE() {
      return tr`Nặng`;
    },
    get CATTLE_MOVE() {
      return tr`Chuyển chuồng`;
    },
    get ISOLATION() {
      return tr`Cách ly`;
    },
    get SUPPLY() {
      return tr`Xin vật tư`;
    },
    get FEED() {
      return tr`Thức ăn`;
    },
    get MEDICATION() {
      return tr`Thuốc, vắc-xin`;
    },
    COMPLETED: 'Xong',
    get CANCELLED() {
      return tr`Đã huỷ`;
    },
    get IN_PROGRESS() {
      return tr`Đang làm`;
    },
    get PLANNED() {
      return tr`Đã lên lịch`;
    },
  },
  // Getters, not a spread: a spread would read every label once, at import, before a language is active.
  Object.getOwnPropertyDescriptors(PRIORITY),
);
const PRIMARY = [
  'code',
  'cattleCode',
  'name',
  'itemName',
  'title',
  'taskContent',
  'vaccineName',
  'diagnosis',
  'cattleCodes',
];
const HIDDEN = /(^id$|Id$|^farmId$|At$|^deletedAt$|^version$|^createdBy|^updatedBy)/;
const DATE = /^\d{4}-\d{2}-\d{2}(T\d{2}:\d{2}(:\d{2}(\.\d+)?)?Z?)?$/;

const valueText = (key: string, v: unknown, names: Names): string | null => {
  if (v == null || v === '') return null;
  if (key === 'barnId') return names.barns.get(String(v)) ?? null;
  if (key === 'productionBatchId') return names.lots.get(String(v)) ?? null;
  if (typeof v === 'boolean') return v ? tr`Có` : tr`Không`;
  if (typeof v === 'number')
    return /Price|amount|Amount/.test(key)
      ? tr`${v.toLocaleString('vi-VN')} đ`
      : /Kg$/.test(key)
        ? `${v.toLocaleString('vi-VN')} kg`
        : v.toLocaleString('vi-VN');
  if (typeof v === 'string') {
    if (ENUMS[v]) return ENUMS[v];
    if (DATE.test(v)) return v.endsWith('Z') ? `${whenText(v.slice(0, 10))}` : whenText(v);
    return /status|priority|^type$|^state$|severity|frequency|Kind$|Type$|Scope$|^predictedLabel$/i.test(
      key,
    )
      ? agentValueLabel(v, i18n.locale)
      : v;
  }
  return null;
};

const facts = (
  item: Record<string, unknown>,
  names: Names,
  skip: string[] = [],
  tool?: AgentMessage['toolName'],
): Row[] =>
  Object.entries(item)
    .filter(
      ([k]) =>
        !skip.includes(k) &&
        (!HIDDEN.test(k) ||
          k === 'barnId' ||
          k === 'productionBatchId' ||
          k === 'scheduledAt' ||
          k === 'dueAt' ||
          k === 'openedAt' ||
          k === 'handedInAt'),
    )
    .map(([k, v]) => ({
      label: FIELD_LABELS[k] ?? agentFieldLabel(k, i18n.locale),
      value:
        (tool === 'cattle.get' || tool === 'cattle.list') && k === 'status' && v === 'ACTIVE'
          ? tr`Đang nuôi`
          : valueText(k, v, names),
    }))
    .filter((r): r is Row => !!r.value);

export interface ReadView {
  /** Localized count for lists, including how many are shown when partial. */
  count: string | null;
  /** A list answer: one line per record. */
  items: {
    key: string;
    title: string;
    sub?: string;
    extra?: string | null;
    details?: Row[];
    slot?: AvailableSlot | null;
  }[];
  /** A one-record or summary answer. */
  rows: Row[];
  truncated?: boolean;
  notes?: string[];
  sections?: { title: string; rows: Row[]; notes?: string[] }[];
}

const fcrReadView = (data: Record<string, unknown>): ReadView => {
  const number = new Intl.NumberFormat(i18n.locale || 'vi', { maximumFractionDigits: 6 });
  const ratio = data.fcr;
  const hasRatio = typeof ratio === 'number' && Number.isFinite(ratio) && ratio >= 0;
  const rows: Row[] = [
    {
      label: tr`Hệ số chuyển đổi thức ăn (FCR)`,
      value: hasRatio ? number.format(ratio) : tr`Chưa tính được`,
    },
  ];
  const weights = [
    { value: data.totalFeedKg, label: tr`Thức ăn đã ghi` },
    { value: data.totalGainKg, label: tr`Tăng trọng` },
  ];
  for (const { value, label } of weights) {
    if (typeof value === 'number' && Number.isFinite(value)) {
      rows.push({ label, value: `${number.format(value)} kg` });
    }
  }
  const reasons: unknown[] = Array.isArray(data.reasons) ? data.reasons : [];
  const notes: string[] = [];
  if (!hasRatio) {
    for (const code of new Set(reasons)) {
      if (typeof code !== 'string') continue;
      const reason = knownFcrReasonText(code);
      if (reason) notes.push(reason);
    }
  }
  return { count: null, items: [], rows, notes };
};

const summaryObject = (value: unknown): Record<string, unknown> | null =>
  value !== null && typeof value === 'object' && !Array.isArray(value)
    ? (value as Record<string, unknown>)
    : null;

const batchReadView = (data: Record<string, unknown>): ReadView => {
  const fmt = formatters(detectLocale(i18n.locale));
  const sections: NonNullable<ReadView['sections']> = [];
  const rows: Row[] = [];
  const name = str(data.batchName)?.trim();
  if (name) rows.push({ label: tr`Tên lô`, value: name });

  // Core returns local business clocks and dates. UTC is only a formatting carrier, not a conversion.
  const addDate = (list: Row[], label: string, value: unknown, dateOnly: boolean) => {
    if (typeof value !== 'string') return;
    const valid = dateOnly
      ? /^\d{4}-\d{2}-\d{2}$/.test(value)
      : DATE.test(value) && value.includes('T') && !value.endsWith('Z');
    if (!valid) return;
    const date = new Date(dateOnly ? `${value}T00:00:00Z` : `${value}Z`);
    if (!Number.isFinite(date.getTime()) || date.toISOString().slice(0, 10) !== value.slice(0, 10))
      return;
    list.push({ label, value: fmt.date(date, dateOnly ? 'date' : 'dateTime', 'UTC') });
  };
  addDate(rows, tr`Bắt đầu kỳ`, data.from, false);
  addDate(rows, tr`Kết thúc kỳ (không tính mốc này)`, data.to, false);

  const addCount = (list: Row[], label: string, value: unknown, head = false) => {
    if (typeof value !== 'number' || !Number.isSafeInteger(value) || value < 0) return;
    const display = fmt.number(value);
    list.push({ label, value: head ? tr`${display} con` : display });
  };
  const herd = summaryObject(data.herd);
  const herdRows: Row[] = [];
  addCount(herdRows, tr`Đang nuôi hiện tại`, herd?.currentActiveHeadcount, true);
  addCount(herdRows, tr`Có mặt trong kỳ`, herd?.windowMemberCount, true);
  addCount(herdRows, tr`Đã bán trong kỳ`, herd?.soldInWindowCount, true);
  if (herdRows.length) sections.push({ title: tr`Đàn bò`, rows: herdRows });

  const fcr = summaryObject(data.fcr);
  if (fcr) {
    const report = fcrReadView(fcr);
    sections.push({ title: tr`Hiệu quả thức ăn`, rows: report.rows, notes: report.notes });
  }

  const feeding = summaryObject(data.feeding);
  const feedingRows: Row[] = [];
  addCount(feedingRows, tr`Số lần cho ăn đã ghi`, feeding?.activeLogCount);
  addCount(feedingRows, tr`Số lần chưa quy đổi sang kg`, feeding?.unconvertedLogCount);
  if (feedingRows.length) sections.push({ title: tr`Nhật ký cho ăn`, rows: feedingRows });

  const health = summaryObject(data.health);
  const healthRows: Row[] = [];
  addCount(healthRows, tr`Số ghi nhận sức khỏe`, health?.observationCount);
  addCount(healthRows, tr`Số ghi nhận mức nặng`, health?.severeObservationCount);
  addCount(healthRows, tr`Số lần điều trị`, health?.treatmentCount);
  if (healthRows.length) sections.push({ title: tr`Sức khỏe`, rows: healthRows });

  const finance = summaryObject(data.financial);
  // The scoped report currently emits VND. Do not guess the currency of a legacy or malformed result.
  if (finance?.currency === 'VND') {
    const financeRows: Row[] = [];
    addDate(financeRows, tr`Bắt đầu kỳ thu–chi`, finance.financialFromDate, true);
    addDate(
      financeRows,
      tr`Kết thúc kỳ thu–chi (không tính mốc này)`,
      finance.financialToDate,
      true,
    );
    const moneyRows = [
      { label: tr`Doanh thu đã xác định`, value: finance.revenue },
      { label: tr`Chi phí đã xác định`, value: finance.identifiedExpenses },
      { label: tr`Chênh lệch thu–chi đã xác định`, value: finance.periodDifference },
    ].flatMap(({ label, value }) =>
      typeof value === 'number' && Number.isFinite(value)
        ? [{ label, value: fmt.money(value) }]
        : [],
    );
    if (moneyRows.length) {
      sections.push({
        title: tr`Thu–chi của lô`,
        rows: [...financeRows, ...moneyRows],
        notes: [tr`Chênh lệch này chỉ tính các khoản đã xác định cho lô, không phải lợi nhuận.`],
      });
    }
  }
  return { count: null, items: [], rows, sections };
};

const workReadRows = (
  data: Record<string, unknown>,
  names: Names,
  showDescription = false,
): Row[] => {
  const fmt = formatters(detectLocale(i18n.locale));
  const { scheduled, deadline, progress } = workReadFacts(data);
  const rows: Row[] = [];
  const status = data.status;
  if (status === 'COMPLETED') rows.push({ label: FIELD_LABELS.status, value: tr`Đã xong` });
  if (status === 'PLANNED' || status === 'IN_PROGRESS' || status === 'CANCELLED') {
    rows.push({ label: FIELD_LABELS.status, value: ENUMS[status] });
  }
  if (progress !== null) rows.push({ label: tr`Tiến độ`, value: fmt.percent(progress) });
  if (scheduled)
    rows.push({ label: tr`Bắt đầu dự kiến`, value: fmt.date(scheduled, 'dateTime', 'UTC') });
  if (deadline)
    rows.push({ label: FIELD_LABELS.dueAt, value: fmt.date(deadline, 'dateTime', 'UTC') });
  const assigned = data.assignedMembershipId;
  const assignee =
    assigned === null
      ? tr`Chưa giao`
      : typeof assigned === 'string'
        ? names.people.get(assigned)
        : undefined;
  if (assignee) rows.push({ label: tr`Người làm`, value: assignee });
  const description = showDescription ? str(data.description)?.trim() : null;
  if (description) rows.push({ label: tr`Nội dung`, value: description });
  return rows;
};

const feedingReadRows = (data: Record<string, unknown>, names: Names): Row[] => {
  const fmt = formatters(detectLocale(i18n.locale));
  const { frequency, occurrence, start, end, time, amount, minutes } = feedingReadFacts(data);
  const rows: Row[] = [];
  const add = (label: string, value?: string | null) => {
    if (value) rows.push({ label, value });
  };
  const barnId = str(data.barnId);
  const batchId = str(data.productionBatchId);
  const feedId = str(data.feedTypeId);
  const workerId = str(data.assignedMembershipId);
  if (barnId) add(FIELD_LABELS.barnId, names.barns.get(barnId));
  if (batchId) add(FIELD_LABELS.productionBatchId, names.lots.get(batchId));
  if (feedId) add(tr`Thức ăn`, names.feeds.get(feedId));
  if (typeof amount === 'number') {
    add(tr`Mỗi lần`, fmt.number(amount, { maximumFractionDigits: 20 }));
    add(
      tr`Đơn vị hiện tại`,
      (feedId && names.feedUnits.get(feedId)) || tr`Chưa xác minh được đơn vị`,
    );
  } else if (amount) add(FIELD_LABELS.plannedQuantity, amount);
  if (frequency === 'ONCE') add(tr`Tần suất`, tr`Một lần`);
  if (frequency === 'DAILY') add(tr`Tần suất`, tr`Hằng ngày`);
  if (occurrence) add(tr`Ngày giờ`, fmt.date(occurrence, 'dateTime', 'UTC'));
  if (start) add(tr`Ngày bắt đầu`, fmt.date(start, 'date', 'UTC'));
  if (end) add(tr`Ngày kết thúc`, fmt.date(end, 'date', 'UTC'));
  if (time) add(FIELD_LABELS.scheduledAt, fmt.date(time, 'time', 'UTC'));
  if (minutes !== null) add(tr`Làm trong`, tr`${minutes} phút`);
  if (data.assignedMembershipId === null) add(tr`Người làm`, tr`Chưa giao`);
  else if (workerId) add(tr`Người làm`, names.people.get(workerId));
  const status = data.status;
  if (status === 'COMPLETED') add(FIELD_LABELS.status, tr`Đã xong`);
  if (status === 'PLANNED' || status === 'IN_PROGRESS' || status === 'CANCELLED') {
    add(FIELD_LABELS.status, ENUMS[status]);
  }
  return rows;
};

/** Turns a read tool's stored result into lines a farmer reads; ids become names, enums words. */
export const readView = (m: AgentMessage, names: Names): ReadView => {
  const data = (m.data ?? null) as Record<string, unknown> | null;
  if (!data) return { count: null, items: [], rows: [] };
  if (m.toolName === 'herd.report') {
    const { counts, truncated } = herdReadFacts(data);
    const number = new Intl.NumberFormat(i18n.locale || 'vi');
    return {
      count: null,
      items: [],
      truncated,
      rows: counts.map(({ key, value }) => ({
        label: FIELD_LABELS[key],
        value: tr`${number.format(value)} con`,
      })),
    };
  }
  if (m.toolName === 'fcr.summary') return fcrReadView(data);
  if (m.toolName === 'fattening.summary') return batchReadView(data);
  if (m.toolName === 'feeding.schedule.get') {
    return { count: null, items: [], rows: feedingReadRows(data, names) };
  }
  if (m.toolName === 'work.get') {
    const rows = workReadRows(data, names, true);
    const title = str(data.title)?.trim();
    if (title) rows.unshift({ label: FIELD_LABELS.title, value: title });
    return { count: null, items: [], rows };
  }
  if (Array.isArray(data.items)) {
    const { items, total: totalCount } = visibleReadPage(
      data.items as Record<string, unknown>[],
      summaryObject(data.page)?.totalElements,
    );
    const { number } = formatters(detectLocale(i18n.locale));
    const shown = number(items.length);
    const total = number(totalCount);
    return {
      count:
        items.length < totalCount
          ? tr`Hiển thị ${shown} trong ${total} kết quả`
          : tr`${total} kết quả`,
      items: items.map((item, i) => {
        if (m.toolName === 'work.availability' || m.toolName === 'work.assignee.list') {
          const id = str(item.membershipId);
          const title =
            str(item.displayName)?.trim() ||
            (id && names.people.get(id)) ||
            (id && id === data.viewerMembershipId ? tr`Bạn` : tr`Chưa có tên thành viên`);
          const key = id || String(i);
          if (m.toolName === 'work.assignee.list') return { key, title };
          const verified = item.availabilityVerified === true;
          const sub =
            verified && item.state === 'AVAILABLE'
              ? tr`Không trùng lịch`
              : verified && item.state === 'CONFLICT'
                ? tr`Trùng lịch`
                : tr`Chưa xác minh lịch`;
          return { key, title, sub, slot: id ? availableSlot(data, item) : null };
        }
        if (m.toolName === 'feeding.schedule.list') {
          return {
            key: String(item.id ?? i),
            title: str(item.title)?.trim() || tr`Lịch cho ăn`,
            details: feedingReadRows(item, names),
          };
        }
        if (m.toolName === 'work.list') {
          return {
            key: String(item.id ?? i),
            title: str(item.title)?.trim() || tr`Mục ${i + 1}`,
            details: workReadRows(item, names),
          };
        }
        const key = PRIMARY.find((k) => typeof item[k] === 'string' && item[k]);
        const rest = facts(item, names, key ? [key, 'note'] : ['note'], m.toolName);
        const occupancy =
          typeof item.capacity === 'number' && typeof item.occupancy === 'number'
            ? tr`${item.occupancy}/${item.capacity} con`
            : null;
        return {
          key: String(item.id ?? i),
          title: key ? String(item[key]) : (rest[0]?.value ?? tr`Mục ${i + 1}`),
          sub: rest
            .filter(
              (r) =>
                !(
                  occupancy &&
                  (r.label === FIELD_LABELS.capacity || r.label === FIELD_LABELS.occupancy)
                ),
            )
            .slice(0, 3)
            .map((r) => r.value)
            .join(' · '),
          extra: occupancy,
        };
      }),
      rows: [],
    };
  }
  return { count: null, items: [], rows: facts(data, names, [], m.toolName).slice(0, 10) };
};

/** The recorded facts an advice was grounded on. */
export const adviceFacts = (m: AgentMessage): Row[] => {
  const data = m.data as {
    facts?: { label: string; value: unknown; unit: string | null }[];
  } | null;
  return (data?.facts ?? []).map((f) => ({
    label: agentFieldLabel(f.label, i18n.locale),
    value: `${agentValueLabel(String(f.value ?? '—'), i18n.locale)}${f.unit ? ` ${f.unit}` : ''}`,
  }));
};

// The answer text joins the request the server reads, so it keeps the server's Vietnamese date phrasing
// (AgentDraftSourcePolicy); only the label is translated.
/** The next weekdays as quick date answers: { label: "T2", day: "12/10", text: "ngày 12/10/2026" }. */
export const nextDays = (count: number, from = new Date()) =>
  Array.from({ length: count }, (_, i) => {
    const d = new Date(from.getFullYear(), from.getMonth(), from.getDate() + i + 1);
    return {
      label: weekday(d.getDay()),
      day: `${pad(d.getDate())}/${pad(d.getMonth() + 1)}`,
      // eslint-disable-next-line lingui/no-unlocalized-strings -- request text the server parses
      text: `ngày ${pad(d.getDate())}/${pad(d.getMonth() + 1)}/${d.getFullYear()}`,
    };
  });

/** Quick date+time presets for SCHEDULED_AT clarifications (always include both date and clock time). */
export const datetimeOptions = (from = new Date()) => {
  const slots = [
    { days: 1, hour: 8, minute: 30 },
    { days: 1, hour: 14, minute: 0 },
    { days: 2, hour: 8, minute: 30 },
  ];
  return slots.map((slot) => {
    const d = new Date(
      from.getFullYear(),
      from.getMonth(),
      from.getDate() + slot.days,
      slot.hour,
      slot.minute,
    );
    const hm = `${pad(d.getHours())}:${pad(d.getMinutes())}`;
    return {
      label: `${weekday(d.getDay())} ${pad(d.getDate())}/${pad(d.getMonth() + 1)}`,
      value: hm,
      // eslint-disable-next-line lingui/no-unlocalized-strings -- request text the server parses
      text: `ngày ${pad(d.getDate())}/${pad(d.getMonth() + 1)}/${d.getFullYear()} lúc ${hm}`,
      isoLocal: toDateTimeLocal(d),
    };
  });
};

/** Quick planned-finish presets anchored to the task's start time when present in the prior prompt. */
export const busyUntilOptions = (request: string | undefined) => {
  const start = parseStartDateTime(request);
  if (!start) return [];
  const startDay = start.toISOString().slice(0, 10);
  const fmt = formatters(detectLocale(i18n.locale));
  const offsets = [
    { minutes: 30, label: tr`+30 phút` },
    { minutes: 60, label: tr`+1 giờ` },
    { minutes: 120, label: tr`+2 giờ` },
  ];
  return offsets.map((o) => {
    const end = new Date(start.getTime() + o.minutes * 60_000);
    const isoLocal = end.toISOString().slice(0, 16);
    const clock = isoLocal.slice(11);
    return {
      label: o.label,
      value: isoLocal.startsWith(startDay) ? clock : `${fmt.date(end, 'date', 'UTC')} · ${clock}`,
      text: busyUntilAnswer(isoLocal),
      isoLocal,
    };
  });
};

/** Who answers, as the panel names it. */
export const MODE_LABEL: Record<AiMode, string> = {
  PLATFORM: 'AI SmartCattle',
  get BYOK() {
    return tr`Khoá AI của trại`;
  },
  get HYBRID() {
    return tr`Kết hợp`;
  },
};
