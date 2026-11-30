import { i18n, type MessageDescriptor } from '@lingui/core';
import { msg } from '@lingui/core/macro';
import { platformNav, platformSettingsNav } from '@/layouts/platformNav';
import { tenantNav } from '@/layouts/tenantNav';
import type { AppSurface } from '@/config/surface';

/**
 * The browser tab title for every page: "<Page> · SmartCattle" (the page name first, so it survives a narrow tab),
 * "SmartCattle · Quản lý trại bò thịt" on the landing page, and "<Page> · SmartCattle Admin" on the Super Admin host.
 * Page names come from the same menus the app shows, so a new tab gets its title on its own.
 */
const BRAND = 'SmartCattle';
const ADMIN = 'SmartCattle Admin';

const PUBLIC: Record<string, MessageDescriptor> = {
  '/login': msg`Đăng nhập`,
  '/register': msg`Tạo trại mới`,
  '/forgot-password': msg`Quên mật khẩu`,
  '/reset-password': msg`Đặt lại mật khẩu`,
  '/verify-email': msg`Xác nhận email`,
  '/worker-invitation': msg`Lời mời nhân viên`,
  '/terms': msg`Điều khoản sử dụng`,
  '/privacy': msg`Chính sách bảo mật`,
};

const TENANT_EXACT: Record<string, MessageDescriptor> = {
  '/app/billing/return': msg`Xác nhận thanh toán`,
  '/app/billing/cancel': msg`Huỷ thanh toán`,
};

const tenantItems = tenantNav.flatMap((group) => group.items);

const longestMatch = <T>(path: string, items: T[], to: (item: T) => string) =>
  items
    .filter((item) => {
      const p = to(item);
      return path === p || path.startsWith(`${p}/`);
    })
    .sort((a, b) => to(b).length - to(a).length)[0];

export const titleFor = (path: string, surface: AppSurface): string => {
  const clean = path.replace(/\/+$/, '') || '/';
  if (surface === 'platform') {
    const item = longestMatch(clean, [...platformNav, platformSettingsNav], (i) => `/${i.path}`);
    return item ? `${i18n._(item.label)} · ${ADMIN}` : ADMIN;
  }
  if (surface === 'marketing') {
    const fixed = PUBLIC[clean];
    if (fixed) return `${i18n._(fixed)} · ${BRAND}`;
    return `${BRAND} · ${i18n._(msg`Quản lý trại bò thịt`)}`;
  }
  if (clean === '/') return `${BRAND} · ${i18n._(msg`Quản lý trại bò thịt`)}`;
  const fixed = PUBLIC[clean] ?? TENANT_EXACT[clean];
  if (fixed) return `${i18n._(fixed)} · ${BRAND}`;
  const item = longestMatch(clean, tenantItems, (i) => i.to);
  return item ? `${i18n._(item.label)} · ${BRAND}` : BRAND;
};

/** Keeps document.title in step with the route and the language; returns the unsubscribe. */
export const watchDocumentTitle = (
  router: {
    state: { location: { pathname: string } };
    subscribe: (fn: (s: { location: { pathname: string } }) => void) => () => void;
  },
  surface: AppSurface,
) => {
  // The locale is activated by LanguageProvider after this runs; until then keep index.html's title.
  const apply = (path: string) => {
    if (!i18n.locale) return;
    document.title = titleFor(path, surface);
  };
  apply(router.state.location.pathname);
  const offRoute = router.subscribe((state) => apply(state.location.pathname));
  const onLocale = () => apply(router.state.location.pathname);
  i18n.on('change', onLocale);
  return () => {
    offRoute();
    i18n.removeListener('change', onLocale);
  };
};
