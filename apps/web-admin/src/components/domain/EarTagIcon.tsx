import React from 'react';
import { Tag } from 'lucide-react';

/** The ear-tag mark beside a tag or cow code: always the project green, whatever the tag's state. */
export const EarTagIcon: React.FC<{ className?: string }> = ({ className = 'h-4 w-4' }) => (
  <Tag className={`shrink-0 text-brand-ink ${className}`} aria-hidden />
);
