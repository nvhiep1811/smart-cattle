// The navigation column's folded state and the fold's timing, shared by the column and the layout around it.

const COLLAPSE_KEY = 'sc_nav_collapsed';

/** Whether the column was left folded (kept per browser). */
export const readNavCollapsed = () => {
  try {
    return localStorage.getItem(COLLAPSE_KEY) === '1';
  } catch {
    return false;
  }
};

export const saveNavCollapsed = (collapsed: boolean) => {
  try {
    localStorage.setItem(COLLAPSE_KEY, collapsed ? '1' : '0');
  } catch {
    // Private mode: the column stays as it is for this tab only.
  }
};

/** The fold's timing, shared with the layout that slides the page beside the column. */
export const NAV_FOLD_MS = 260;
export const NAV_FOLD_EASING = 'cubic-bezier(.2,.8,.2,1)';
