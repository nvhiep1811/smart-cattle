import type { MessageDescriptor } from '@lingui/core';
import { msg } from '@lingui/core/macro';
import {
  CreditCard,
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
  label: MessageDescriptor;
  icon: LucideIcon;
}

/**
 * Single source of the Super Admin menu: one flat list (a few tabs need no group headings), with
 * Cài đặt pinned to the bottom of the column. Add a tab here and a page in modules/platform/<tab>/.
 */
export const platformNav: PlatformNavItem[] = [
  { path: 'dashboard', label: msg`Tổng quan`, icon: LayoutDashboard },
  { path: 'users', label: msg`Người dùng`, icon: Users },
  { path: 'messages', label: msg`Tin nhắn`, icon: MessageSquare },
  { path: 'tickets', label: msg`Đơn hỗ trợ`, icon: Ticket },
  { path: 'plans', label: msg`Gói dịch vụ`, icon: CreditCard },
];

export const platformSettingsNav: PlatformNavItem = {
  path: 'settings',
  label: msg`Cài đặt`,
  icon: Settings,
};
