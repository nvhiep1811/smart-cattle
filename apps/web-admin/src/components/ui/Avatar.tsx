import React from 'react';

const PALETTE = [
  'bg-brand-soft text-brand-ink',
  'bg-sky-100 text-sky-800',
  'bg-amber-100 text-amber-800',
  'bg-violet-100 text-violet-800',
  'bg-zinc-200 text-zinc-700',
  'bg-teal-100 text-teal-800',
];

const initialsOf = (name: string) => {
  const parts = name.trim().split(/\s+/);
  if (parts.length === 1) return parts[0].slice(0, 2).toUpperCase();
  return (parts[parts.length - 2][0] + parts[parts.length - 1][0]).toUpperCase();
};

// Stable color per name so the same person looks the same everywhere.
const colorOf = (name: string) =>
  PALETTE[[...name].reduce((sum, ch) => sum + ch.charCodeAt(0), 0) % PALETTE.length];

interface AvatarProps {
  name: string;
  size?: number;
  className?: string;
}

export const Avatar: React.FC<AvatarProps> = ({ name, size = 32, className = '' }) => (
  <span
    aria-hidden="true"
    style={{ width: size, height: size, fontSize: size >= 36 ? 14 : 11 }}
    className={`inline-flex shrink-0 items-center justify-center rounded-full font-bold ${colorOf(name)} ${className}`}
  >
    {initialsOf(name)}
  </span>
);
