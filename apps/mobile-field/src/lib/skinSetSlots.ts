/** Shared photo requirements for cattle intake and health readings. */
export const SIDES = ['LEFT', 'FRONT', 'RIGHT', 'REAR'] as const;
export type Side = (typeof SIDES)[number];
export const CLOSE_UPS = 2;
