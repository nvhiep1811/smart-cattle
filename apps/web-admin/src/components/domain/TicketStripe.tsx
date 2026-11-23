/** Diagonal brand stripe under a ticket's action bar (the "shipping label" edge of the design). */
export const TicketStripe = () => (
  <div
    aria-hidden
    className="h-[3px] shrink-0"
    style={{
      backgroundImage:
        'repeating-linear-gradient(45deg, var(--color-brand) 0 16px, transparent 16px 24px, color-mix(in srgb, var(--color-brand) 45%, var(--color-surface)) 24px 40px, transparent 40px 48px)',
      backgroundSize: '68px 3px',
    }}
  />
);
