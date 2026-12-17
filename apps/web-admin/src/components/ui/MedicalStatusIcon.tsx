import React from 'react';
import { glassBadgeClass } from './classes';

export type MedicalStatus = 'healthy' | 'sick' | 'urgent';

const CROSS =
  'M9.5 3.5C9.5 2.67 10.17 2 11 2h2c.83 0 1.5.67 1.5 1.5v6h6c.83 0 1.5.67 1.5 1.5v2c0 .83-.67 1.5-1.5 1.5h-6v6c0 .83-.67 1.5-1.5 1.5h-2c-.83 0-1.5-.67-1.5-1.5v-6h-6C2.67 14.5 2 13.83 2 13v-2c0-.83.67-1.5 1.5-1.5h6v-6Z';

/**
 * Unified medical cross emblem. Healthy is calm (brand green on light surfaces, white on emerald headers); a case
 * turns it red, and an urgent / unapproved illness report blinks.
 *
 * `glass` (emerald card headers): the white cross sits in the same round glass as the header's buttons, and a case
 * shows only as a red dot on it, like the other buttons' notification dots, so the header stays one family.
 */
export const MedicalStatusIcon: React.FC<{
  status: MedicalStatus;
  /** `brand` for emerald sidebar/card headers; `plain` for light/dark table & sheet surfaces. */
  surface?: 'brand' | 'plain';
  /** Round glass badge for emerald card headers (implies the brand surface). */
  glass?: boolean;
  size?: number;
  label?: string;
  className?: string;
}> = ({ status, surface = 'plain', glass = false, size = 18, label, className = '' }) => {
  const a11y = {
    role: label ? 'img' : undefined,
    'aria-label': label,
    'aria-hidden': label ? undefined : true,
    title: label,
  } as const;

  if (glass) {
    return (
      <span {...a11y} className={`${glassBadgeClass} ${className}`}>
        <svg viewBox="0 0 24 24" width={size} height={size} aria-hidden className="block">
          <path d={CROSS} fill="currentColor" />
        </svg>
        {status !== 'healthy' && (
          <span aria-hidden className="absolute -right-0.5 -top-0.5 flex h-3 w-3">
            {status === 'urgent' && (
              <span className="absolute inset-0 rounded-full bg-[#ff3b30] opacity-75 motion-safe:animate-ping" />
            )}
            <span className="relative h-3 w-3 rounded-full bg-[#ff3b30] shadow-[0_0_0_2px_rgba(255,255,255,0.9)]" />
          </span>
        )}
      </span>
    );
  }

  const onBrand = surface === 'brand';
  const fill =
    status === 'healthy'
      ? onBrand
        ? 'rgba(255, 255, 255, 0.92)'
        : 'var(--color-brand)'
      : onBrand
        ? '#ff3b30'
        : 'var(--color-danger)';
  const stroke = onBrand && status !== 'healthy' ? 'rgba(255, 255, 255, 0.92)' : 'none';
  const strokeWidth = onBrand && status !== 'healthy' ? 1.7 : 0;
  const blink =
    status === 'urgent'
      ? onBrand
        ? 'motion-safe:animate-[sc-medical-blink-brand_1s_ease-in-out_infinite]'
        : 'motion-safe:animate-[sc-medical-blink_1s_ease-in-out_infinite]'
      : '';

  return (
    <span
      {...a11y}
      className={`inline-flex shrink-0 items-center justify-center ${blink} ${className}`}
    >
      <svg
        viewBox="0 0 24 24"
        width={size}
        height={size}
        aria-hidden
        className="block overflow-visible"
      >
        <path
          d={CROSS}
          fill={fill}
          stroke={stroke}
          strokeWidth={strokeWidth}
          strokeLinejoin="round"
          style={{ paintOrder: 'stroke fill' }}
        />
      </svg>
    </span>
  );
};
