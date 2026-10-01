import {
  BarChart3,
  Camera,
  ClipboardCheck,
  CreditCard,
  Layers,
  LayoutDashboard,
  LifeBuoy,
  Smartphone,
  Warehouse,
  type LucideIcon,
} from 'lucide-react';

export interface TenantNavItem {
  to: string;
  label: string;
  icon: LucideIcon;
  end?: boolean;
}

export interface TenantNavGroup {
  label: string;
  items: TenantNavItem[];
}

// Farm portal menu. Add a tab here and its route in routes/tenantRouter.tsx.
export const tenantNav: TenantNavGroup[] = [
  {
    label: 'Quản trị trang trại',
    items: [
      { to: '/app', label: 'Bảng điều khiển', icon: LayoutDashboard, end: true },
      { to: '/app/approvals', label: 'Duyệt dữ liệu thực địa', icon: ClipboardCheck },
      { to: '/app/cattle', label: 'Hồ sơ đàn bò', icon: Layers },
      { to: '/app/barns', label: 'Chuồng trại', icon: Warehouse },
      { to: '/app/reports', label: 'Báo cáo & tăng trọng', icon: BarChart3 },
      { to: '/app/ai-scan', label: 'AI chẩn đoán bệnh', icon: Camera },
      { to: '/app/staff', label: 'Cấp tài khoản mobile', icon: Smartphone },
      { to: '/app/billing', label: 'Gói cước & hạn mức', icon: CreditCard },
    ],
  },
  {
    label: 'Trợ giúp',
    items: [{ to: '/app/support', label: 'Hỗ trợ', icon: LifeBuoy }],
  },
];
