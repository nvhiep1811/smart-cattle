export function currentTicketData<T>(query: { isPlaceholderData: boolean; data: T }) {
  return query.isPlaceholderData ? undefined : query.data;
}

export function ticketRange(page: number, size: number, rows: number, pages?: number) {
  const current = pages === undefined ? page : Math.min(page, Math.max(0, pages - 1));
  if (current !== page || !rows) return { page: current, first: 0, last: 0 };
  return { page, first: page * size + 1, last: page * size + rows };
}
