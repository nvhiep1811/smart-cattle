/** A timeout is not evidence of rejection. Only a confirmed refusal can take the review route. */
export async function routeObservation<T>(
  submit: () => Promise<T>,
  archive: () => Promise<{ id: string }>,
  status: (e: unknown) => number,
) {
  try {
    return { kind: 'normal' as const, value: await submit() };
  } catch (original) {
    if (![404, 409].includes(status(original))) throw original;
    try {
      const receipt = await archive();
      if (!receipt?.id) throw new Error('Missing late report receipt');
      return { kind: 'late' as const, value: receipt };
    } catch (error) {
      // A wrong task or full barn can also reject this report. Only Core knows if a sale exists.
      if ([404, 409].includes(status(error))) throw original;
      throw error;
    }
  }
}
