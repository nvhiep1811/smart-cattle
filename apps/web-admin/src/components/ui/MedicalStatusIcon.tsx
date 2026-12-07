import React from 'react';

export type MedicalStatus = 'healthy' | 'sick' | 'urgent';

/**
 * Unified, pill-free medical cross emblem using only two colours (green = healthy, red = sick/active case,
 * blinking red = urgent / unapproved illness report awaiting owner decision).
 *
 * On emerald brand headers (`surface="brand"`), a thin silhouette stroke hugs the cross path itself (never a box
 * or frosted pill) so red-on-green stays crisp without chromatic vibration.
 */
export const MedicalStatusIcon: React.FC<{
  status: MedicalStatus;
  /** `brand` for emerald sidebar/card headers; `plain` for light/dark table & sheet surfaces. */
  surface?: 'brand' | 'plain';
  size?: number;
  label?: string;
  className?: string;
}> = ({ status, surface = 'plain', size = 18, label, className = '' }) => {
  const onBrand = surface === 'brand';
  const fill =
    status === 'healthy'
      ? onBrand
        ? '#4ade80'
        : 'var(--color-brand)'
      : onBrand
        ? '#ff3b30'
        : 'var(--color-danger)';
  const stroke = onBrand
    ? status === 'healthy'
      ? 'rgba(0, 48, 30, 0.25)'
      : 'rgba(255, 255, 255, 0.92)'
    : 'none';
  const strokeWidth = onBrand ? (status === 'healthy' ? 1.1 : 1.7) : 0;
  const blink =
    status === 'urgent'
      ? onBrand
        ? 'motion-safe:animate-[sc-medical-blink-brand_1s_ease-in-out_infinite]'
        : 'motion-safe:animate-[sc-medical-blink_1s_ease-in-out_infinite]'
      : '';

  return (
    <span
      role={label ? 'img' : undefined}
      aria-label={label}
      aria-hidden={label ? undefined : true}
      title={label}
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
          d="M9.5 3.5C9.5 2.67 10.17 2 11 2h2c.83 0 1.5.67 1.5 1.5v6h6c.83 0 1.5.67 1.5 1.5v2c0 .83-.67 1.5-1.5 1.5h-6v6c0 .83-.67 1.5-1.5 1.5h-2c-.83 0-1.5-.67-1.5-1.5v-6h-6C2.67 14.5 2 13.83 2 13v-2c0-.83.67-1.5 1.5-1.5h6v-6Z"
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
