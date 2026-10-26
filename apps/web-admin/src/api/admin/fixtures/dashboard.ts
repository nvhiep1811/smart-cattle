import type { PaymentRow, RegionStats, RevenueStats } from '../stats';

// Sample data shown (with a "Dữ liệu mẫu" label) until the backend ships the stats endpoints.
// Provinces follow the 34 administrative units in force since 01/07/2025.

export const sampleRevenue: RevenueStats = {
  currency: 'VND',
  currentMonth: { month: '2026-09-01', amount: 18_450_000 },
  previousMonth: { month: '2026-08-01', amount: 16_400_000 },
  mrr: 16_900_000,
  activeSubscriptions: 34,
  payingFarms: 34,
  totalFarms: 42,
  pendingReconciliation: 2,
  byMonth: [
    { month: '2026-04-01', amount: 9_200_000 },
    { month: '2026-05-01', amount: 10_800_000 },
    { month: '2026-06-01', amount: 12_100_000 },
    { month: '2026-07-01', amount: 14_000_000 },
    { month: '2026-08-01', amount: 16_400_000 },
    { month: '2026-09-01', amount: 18_450_000 },
  ],
  byPlan: [
    { planCode: 'PRO_12M', planName: 'Gói Chuyên nghiệp 12 tháng', amount: 9_600_000 },
    { planCode: 'STD_1M', planName: 'Gói Tiêu chuẩn 1 tháng', amount: 6_000_000 },
    { planCode: 'PRO_3M', planName: 'Gói Chuyên nghiệp 3 tháng', amount: 2_850_000 },
  ],
};

const regionCommon = {
  totalCustomers: 42,
  newCustomers: 6,
  domestic: 36,
  international: 6,
  byPlan: [
    { planName: 'Miễn phí', farms: 8 },
    { planName: 'Tiêu chuẩn', farms: 20 },
    { planName: 'Chuyên nghiệp', farms: 14 },
  ],
};

export const sampleRegions: Record<'world' | 'vn', RegionStats> = {
  world: {
    scope: 'world',
    ...regionCommon,
    items: [
      { code: 'VN', name: 'Việt Nam', farms: 36, revenue: 16_200_000 },
      { code: 'TH', name: 'Thái Lan', farms: 3, revenue: 1_350_000 },
      { code: 'ID', name: 'Indonesia', farms: 2, revenue: 600_000 },
      { code: 'AU', name: 'Úc', farms: 1, revenue: 300_000 },
    ],
  },
  vn: {
    scope: 'vn',
    ...regionCommon,
    items: [
      { code: 'LD', name: 'Lâm Đồng', farms: 7, revenue: 3_500_000 },
      { code: 'HN', name: 'Hà Nội', farms: 6, revenue: 3_000_000 },
      { code: 'HCM', name: 'TP. Hồ Chí Minh', farms: 6, revenue: 2_500_000 },
      { code: 'DNA', name: 'Đồng Nai', farms: 5, revenue: 2_300_000 },
      { code: 'SL', name: 'Sơn La', farms: 4, revenue: 1_600_000 },
      { code: 'DLK', name: 'Đắk Lắk', farms: 3, revenue: 1_400_000 },
      { code: 'NA', name: 'Nghệ An', farms: 3, revenue: 1_100_000 },
      { code: 'GL', name: 'Gia Lai', farms: 2, revenue: 800_000 },
    ],
  },
};

export const samplePayments: PaymentRow[] = [
  {
    orderCode: '100482',
    farmName: 'Trang trại Ba Vì EcoFarm',
    planName: 'Chuyên nghiệp 12 tháng',
    amount: 3_200_000,
    status: 'APPLIED',
    createdAt: '2026-09-24T08:12:00Z',
  },
  {
    orderCode: '100481',
    farmName: 'HTX Bò thịt Đức Trọng',
    planName: 'Tiêu chuẩn 1 tháng',
    amount: 500_000,
    status: 'RECONCILIATION_REQUIRED',
    createdAt: '2026-09-24T04:40:00Z',
  },
  {
    orderCode: '100480',
    farmName: 'Nông trại Mộc Châu Xanh',
    planName: 'Chuyên nghiệp 3 tháng',
    amount: 950_000,
    status: 'PENDING',
    createdAt: '2026-09-24T02:05:00Z',
  },
  {
    orderCode: '100479',
    farmName: 'Trại bò Phú Giáo',
    planName: 'Tiêu chuẩn 1 tháng',
    amount: 500_000,
    status: 'APPLIED',
    createdAt: '2026-09-23T09:30:00Z',
  },
];
