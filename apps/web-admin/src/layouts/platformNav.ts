import {
  LayoutDashboard,
  MessageSquare,
  Settings,
  Ticket,
  Users,
  type LucideIcon,
} from 'lucide-react';

export interface PlatformNavItem {
  /** Route segment under the console root, e.g. "tickets" → /tickets */
  path: string;
  label: string;
  icon: LucideIcon;
}

export interface PlatformNavSection {
  label: string;
  items: PlatformNavItem[];
}

/**
 * Single source of the Super Admin menu. Add a tab here and a page in
 * modules/platform/<tab>/ — the sidebar and router pick it up.
 */
export const platformNav: PlatformNavSection[] = [
  { label: 'Tổng quan', items: [{ path: 'dashboard', label: 'Dashboard', icon: LayoutDashboard }] },
  {
    label: 'Quản lý',
    items: [
      { path: 'users', label: 'Người dùng', icon: Users },
      { path: 'messages', label: 'Tin nhắn', icon: MessageSquare },
      { path: 'tickets', label: 'Ticket', icon: Ticket },
    ],
  },
  { label: 'Hệ thống', items: [{ path: 'settings', label: 'Cài đặt', icon: Settings }] },
];
