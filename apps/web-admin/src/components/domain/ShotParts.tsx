import { useLingui } from '@lingui/react/macro';
import React, { useState } from 'react';
import { ImageOff, Paperclip, ShieldPlus, Sparkles } from 'lucide-react';
import { useShotUrl, type Edge, type PileShot } from './skinShots';

/**
 * The photo itself, cover-cropped (or whole), at the size it is shown: a soft placeholder while it loads (no spinner),
 * fading in once there, and a mark when it cannot be read. "progressive" shows the 480 thumbnail at once and the whole
 * photo as soon as it is read (the viewer).
 */
export const ShotImage: React.FC<{
  shot: PileShot;
  fit?: 'cover' | 'contain';
  edge?: Edge;
  progressive?: boolean;
  dark?: boolean;
}> = ({ shot, fit = 'cover', edge, progressive = false, dark = false }) => {
  const sized = useShotUrl(shot, progressive ? 480 : edge);
  const whole = useShotUrl(shot, undefined, progressive);
  const url = progressive ? (whole.url ?? sized.url) : sized.url;
  const failed = progressive ? whole.failed && sized.failed : sized.failed;
  const [shown, setShown] = useState<string | null>(null);
  if (url)
    return (
      <img
        src={url}
        alt=""
        draggable={false}
        decoding="async"
        onLoad={() => setShown(url)}
        className={`h-full w-full transition-opacity duration-200 motion-reduce:transition-none ${fit === 'cover' ? 'object-cover' : 'object-contain'} ${shown === url || progressive ? 'opacity-100' : 'opacity-0'}`}
      />
    );
  return (
    <span
      className={`flex h-full w-full items-center justify-center text-ink-muted ${dark ? 'bg-white/6' : 'bg-surface-sunken'} ${failed ? '' : 'motion-safe:animate-pulse'}`}
    >
      {failed ? <ImageOff className="h-5 w-5" aria-hidden /> : null}
    </span>
  );
};

/** What a photo is, as a chip: the AI's verdict in red or green, the separation photo, or a clip. */
export const ShotChip: React.FC<{ shot: PileShot; large?: boolean }> = ({ shot, large }) => {
  const { t } = useLingui();
  const size = large ? 'h-7 px-2.5 text-[13px]' : 'h-6 px-2 text-xs';
  if (shot.kind === 'ai') {
    const bad = shot.label === 'LSD';
    const pct = Math.round(shot.confidence);
    return (
      <span
        className={`inline-flex items-center gap-1 rounded-md font-semibold text-white tabular-nums ${size} ${bad ? 'bg-danger' : 'bg-[#00875a]'}`}
      >
        <Sparkles className="h-3.5 w-3.5" aria-hidden />
        {bad ? t`Nghi LSD ${pct}%` : t`Không nốt ${pct}%`}
      </span>
    );
  }
  return (
    <span
      className={`inline-flex items-center gap-1 rounded-md bg-black/60 font-semibold text-white ${size}`}
    >
      {shot.kind === 'proof' ? (
        <ShieldPlus className="h-3.5 w-3.5" aria-hidden />
      ) : (
        <Paperclip className="h-3.5 w-3.5" aria-hidden />
      )}
      {shot.kind === 'proof' ? t`Ảnh tách bò` : t`Đính kèm`}
    </span>
  );
};
