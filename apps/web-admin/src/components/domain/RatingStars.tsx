import React from 'react';
import { Star } from 'lucide-react';

/** A 1–5 satisfaction score as five small stars, filled up to the score. */
export const RatingStars: React.FC<{ value: number }> = ({ value }) => (
  <span role="img" aria-label={`${value}/5 sao`} className="inline-flex gap-px align-[-2px]">
    {[1, 2, 3, 4, 5].map((n) => (
      <Star
        key={n}
        className={`h-3 w-3 ${n <= value ? 'fill-amber-400 text-amber-400' : 'text-line-strong'}`}
        aria-hidden
      />
    ))}
  </span>
);
