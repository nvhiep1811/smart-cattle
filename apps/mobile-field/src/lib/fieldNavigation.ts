const FOCUSED_FORMS = new Set(['/ask', '/change-password', '/support/new', '/self']);

/** Browsing keeps main destinations available; a form or camera owns the bottom edge. */
export function shouldHideFieldTabs(pathname: string, keyboardOpen: boolean): boolean {
  return (
    keyboardOpen ||
    FOCUSED_FORMS.has(pathname) ||
    pathname === '/scan' ||
    pathname.startsWith('/scan/') ||
    /^\/report\/[^/]+$/.test(pathname)
  );
}
