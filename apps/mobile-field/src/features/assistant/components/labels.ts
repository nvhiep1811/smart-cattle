import { msg } from '@lingui/core/macro';
import type { MessageDescriptor } from '@lingui/core';
import type { MessageKind, ToolName } from '@/api/agent.api';
import type { ProposalField } from '../utils/agentView';

/** What each record proposal writes, as its card's title. */
export const TOOL_TITLE: Partial<Record<ToolName, MessageDescriptor>> = {
  'care_record.create': msg`Ghi chăm sóc`,
  'feeding_log.create': msg`Ghi cho ăn`,
  'vaccination_record.create': msg`Ghi tiêm`,
  'growth_record.create': msg`Ghi cân bò`,
};

/** The small line above an assistant turn. */
export const KIND_LABEL: Record<MessageKind | 'DRAFT', MessageDescriptor> = {
  READ: msg`Tra cứu`,
  ADVICE: msg`Gợi ý tham khảo`,
  CLARIFICATION: msg`Cần thêm thông tin`,
  UNSUPPORTED: msg`Chưa làm được`,
  FAILURE: msg`Có lỗi`,
  DRAFT: msg`Soạn bản ghi`,
};

export const FIELD_LABEL: Record<ProposalField['field'], MessageDescriptor> = {
  cow: msg`Bò`,
  barn: msg`Chuồng`,
  lot: msg`Lô`,
  feed: msg`Thức ăn`,
  work: msg`Việc`,
  result: msg`Kết quả`,
  vaccine: msg`Vắc-xin`,
  dose: msg`Liều`,
  lotNo: msg`Số lô thuốc`,
  reaction: msg`Phản ứng`,
  note: msg`Ghi chú`,
  fed: msg`Đã cho`,
  weight: msg`Cân nặng`,
  when: msg`Lúc`,
};

/** Names of fields in read answers; anything else is shown with its key spelled out. */
export const FACT_LABEL: Record<string, MessageDescriptor> = {
  code: msg`Mã`,
  cattleCode: msg`Mã bò`,
  name: msg`Tên`,
  breed: msg`Giống`,
  sex: msg`Giới tính`,
  status: msg`Trạng thái`,
  capacity: msg`Sức chứa`,
  occupancy: msg`Đang nuôi`,
  birthDate: msg`Ngày sinh`,
  entryDate: msg`Ngày nhập`,
  initialWeightKg: msg`Cân lúc nhập`,
  currentWeightKg: msg`Cân hiện tại`,
  weightKg: msg`Cân nặng`,
  healthStatus: msg`Sức khoẻ`,
  initialHealthStatus: msg`Sức khoẻ lúc nhập`,
  estimatedAgeMonths: msg`Tuổi (tháng)`,
  ageMonths: msg`Tuổi (tháng)`,
  barnName: msg`Chuồng`,
  title: msg`Việc`,
  taskContent: msg`Việc`,
  scheduledAt: msg`Lúc`,
  dueAt: msg`Hạn`,
  scheduledDate: msg`Ngày`,
  priority: msg`Ưu tiên`,
  vaccineName: msg`Vắc-xin`,
  dosage: msg`Liều`,
  diagnosis: msg`Chẩn đoán`,
  symptoms: msg`Triệu chứng`,
  quantity: msg`Số lượng`,
  plannedQuantity: msg`Kế hoạch`,
  actualQuantity: msg`Thực tế`,
  lastTemperature: msg`Nhiệt độ gần nhất`,
  severity: msg`Mức độ`,
  note: msg`Ghi chú`,
  description: msg`Mô tả`,
  progressPercent: msg`Tiến độ`,
};

/** Server enums as words. */
export const ENUM_LABEL: Record<string, MessageDescriptor> = {
  ACTIVE: msg`Đang nuôi`,
  INACTIVE: msg`Ngưng`,
  MALE: msg`Đực`,
  FEMALE: msg`Cái`,
  HEALTHY: msg`Khoẻ`,
  SICK: msg`Ốm`,
  SUSPECTED: msg`Nghi bệnh`,
  MONITORING: msg`Theo dõi`,
  TREATING: msg`Đang điều trị`,
  PLANNED: msg`Chưa làm`,
  IN_PROGRESS: msg`Đang làm`,
  COMPLETED: msg`Xong`,
  CANCELLED: msg`Đã huỷ`,
  PENDING: msg`Đang chờ`,
  LOW: msg`Thấp`,
  NORMAL: msg`Bình thường`,
  HIGH: msg`Cao`,
  URGENT: msg`Gấp`,
  MILD: msg`Nhẹ`,
  MODERATE: msg`Vừa`,
  SEVERE: msg`Nặng`,
};
