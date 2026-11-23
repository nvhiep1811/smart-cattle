import React from 'react';
import { ChevronLeft, ChevronRight } from 'lucide-react';
import { glassIconButtonClass } from './classes';

/** "3/12" with previous / next, for a green panel header (CarePanelHeader actions). */
export const PanelPager: React.FC<{
  position: string;
  prevLabel: string;
  nextLabel: string;
  onPrev?: () => void;
  onNext?: () => void;
}> = ({ position, prevLabel, nextLabel, onPrev, onNext }) => (
  <>
    <span className="text-[13px] font-bold tabular-nums text-white/85">{position}</span>
    <button
      type="button"
      aria-label={prevLabel}
      disabled={!onPrev}
      onClick={onPrev}
      className={`${glassIconButtonClass} disabled:opacity-40`}
    >
      <ChevronLeft className="h-4 w-4" aria-hidden />
    </button>
    <button
      type="button"
      aria-label={nextLabel}
      disabled={!onNext}
      onClick={onNext}
      className={`${glassIconButtonClass} disabled:opacity-40`}
    >
      <ChevronRight className="h-4 w-4" aria-hidden />
    </button>
  </>
);
