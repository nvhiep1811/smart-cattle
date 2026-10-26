import type { TicketCategory } from '@smartcattle/support-core';
import { Bell, CreditCard, UserRound, Wrench, type LucideIcon } from 'lucide-react-native';

export { when, clock, left, monthOf, FIELD_CATEGORIES, STATUS_COLOR } from './timeFormat';

/** Tile icon per category, the same on the card, the create form and the detail header. */
export const CATEGORY_ICON: Record<TicketCategory, LucideIcon> = {
  TECHNICAL: Wrench,
  ACCOUNT: UserRound,
  BILLING: CreditCard,
  OTHER: Bell,
};
