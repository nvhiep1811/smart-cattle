import type { Tone } from '@smartcattle/task-core';

/** task-core's semantic tones as the portal's text colours (light / dark). */
export const TONE_TEXT: Record<Tone, string> = {
  neutral: 'text-ink-muted',
  info: 'text-[#0369a1] dark:text-[#7dd3fc]',
  success: 'text-brand-ink',
  warning: 'text-[#b45309] dark:text-[#fbbf24]',
  danger: 'text-[#d70015] dark:text-[#ff6961]',
};
