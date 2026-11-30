import React, { useEffect } from 'react';
import { NotFound } from '@/components/ui/NotFound';
import { appOrigin } from '@/config/hosts';
import { ThemeProvider } from '@/contexts/ThemeContext';

/**
 * Redirects farm-portal paths opened on the marketing host to `app.<domain>`, preserving query strings
 * and `#hash` fragments (such as `#token=...` from verification/reset emails).
 */
export const RedirectToApp: React.FC = () => {
  const origin = appOrigin();
  const canRedirect = Boolean(origin && origin !== window.location.origin);

  useEffect(() => {
    if (!canRedirect || !origin) return;
    const target = `${origin}${window.location.pathname}${window.location.search}${window.location.hash}`;
    window.location.replace(target);
  }, [canRedirect, origin]);

  if (!canRedirect) {
    return (
      <ThemeProvider>
        <NotFound to="landing" />
      </ThemeProvider>
    );
  }

  return null;
};
