import React from 'react';
import { Link } from 'react-router-dom';
import { BrandLogo } from '@/components/ui/BrandLogo';
import { websiteOrigin } from '@/config/hosts';
import { ThemeProvider } from '@/contexts/ThemeContext';

/**
 * Frame for pages opened from an emailed link (worker invitation, email verification): one centred card
 * on the design tokens, readable on a phone, in the viewer's saved light/dark theme.
 */
export const LinkPageShell: React.FC<{ children: React.ReactNode }> = ({ children }) => {
  const site = websiteOrigin();
  const logoClass =
    'mb-6 inline-flex items-center gap-2.5 text-ink no-underline focus-visible:outline-2 focus-visible:outline-offset-4 focus-visible:outline-focus';

  return (
    <ThemeProvider>
      <main className="flex min-h-dvh flex-col items-center bg-ground px-4 py-8 font-sans text-ink sm:justify-center sm:py-12">
        {site ? (
          <a href={site} className={logoClass}>
            <BrandLogo />
          </a>
        ) : (
          <Link to="/" className={logoClass}>
            <BrandLogo />
          </Link>
        )}
        <section className="w-full max-w-[420px] rounded-[20px] border border-line bg-surface p-6 shadow-[0_24px_48px_-28px_rgba(0,0,0,0.35)] sm:p-8">
          {children}
        </section>
      </main>
    </ThemeProvider>
  );
};

/** Large status icon on top of a link page. */
export const LinkPageIcon: React.FC<{ tone?: 'brand' | 'danger'; children: React.ReactNode }> = ({
  tone = 'brand',
  children,
}) => (
  <span
    className={`mb-4 flex h-12 w-12 items-center justify-center rounded-2xl ${
      tone === 'brand'
        ? 'bg-[color-mix(in_srgb,var(--color-brand)_12%,transparent)] text-brand-ink'
        : 'bg-[color-mix(in_srgb,var(--color-danger)_12%,transparent)] text-danger'
    }`}
  >
    {children}
  </span>
);
