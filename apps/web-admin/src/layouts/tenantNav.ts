import type { MessageDescriptor } from '@lingui/core';
import { msg } from '@lingui/core/macro';
import {
  BarChart3,
  CalendarRange,
  Camera,
  ClipboardCheck,
  ClipboardList,
  CreditCard,
  Layers,
  Package,
  LayoutDashboard,
  LifeBuoy,
  Smartphone,
  Stethoscope,
  Sparkles,
  Warehouse,
  type LucideIcon,
} from 'lucide-react';

export interface TenantNavItem {
  to: string;
  label: MessageDescriptor;
  icon: LucideIcon;
  end?: boolean;
}

export interface TenantNavGroup {
  label: MessageDescriptor;
  items: TenantNavItem[];
}

// Farm portal menu. Add a tab here and its route in routes/tenantRouter.tsx.
export const tenantNav: TenantNavGroup[] = [
  {
    label: msg`Quản trị trang trại`,
    items: [
      { to: '/app', label: msg`Bảng điều khiển`, icon: LayoutDashboard, end: true },
      { to: '/app/tasks', label: msg`Việc hôm nay`, icon: ClipboardList },
      { to: '/app/approvals', label: msg`Duyệt kết quả`, icon: ClipboardCheck },
      { to: '/app/cattle', label: msg`Hồ sơ đàn bò`, icon: Layers },
      { to: '/app/health', label: msg`Sổ bệnh`, icon: Stethoscope },
      { to: '/app/lots', label: msg`Lô nuôi`, icon: CalendarRange },
      { to: '/app/barns', label: msg`Chuồng trại`, icon: Warehouse },
      { to: '/app/inventory', label: msg`Kho`, icon: Package },
      { to: '/app/reports', label: msg`Báo cáo & tăng trọng`, icon: BarChart3 },
      { to: '/app/assistant', label: msg`Trợ lý AI`, icon: Sparkles },
      { to: '/app/ai-scan', label: msg`AI chẩn đoán bệnh`, icon: Camera },
      { to: '/app/staff', label: msg`Nhân viên`, icon: Smartphone },
      { to: '/app/billing', label: msg`Gói cước & hạn mức`, icon: CreditCard },
    ],
  },
  {
    label: msg`Trợ giúp`,
    items: [{ to: '/app/support', label: msg`Hỗ trợ`, icon: LifeBuoy }],
  },
];
