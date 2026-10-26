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

/**
 * Single source of the Super Admin menu: one flat list (a few tabs need no group headings), with
 * Cài đặt pinned to the bottom of the column. Add a tab here and a page in modules/platform/<tab>/.
 */
export const platformNav: PlatformNavItem[] = [
  { path: 'dashboard', label: 'Dashboard', icon: LayoutDashboard },
  { path: 'users', label: 'Người dùng', icon: Users },
  { path: 'messages', label: 'Tin nhắn', icon: MessageSquare },
  { path: 'tickets', label: 'Đơn hỗ trợ', icon: Ticket },
];

export const platformSettingsNav: PlatformNavItem = {
  path: 'settings',
  label: 'Cài đặt',
  icon: Settings,
};
