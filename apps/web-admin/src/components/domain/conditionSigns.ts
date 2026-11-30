/**
 * The ticked signs back out of the text the server keeps them in. It joins sign labels with ", " (a cow's waiting
 * readings) and puts that among the signals it saw with " · " (a case's symptoms: "Hơi sốt 39,3 °C · Ủ rũ, đứng một
 * chỗ · AI hơi nghi viêm da 61%"). A label may hold a comma itself ("Ủ rũ, đứng một chỗ"), so the farm's sign list is
 * matched first, longest label first; whatever is left between ", " is the worker's own words (Khác). The signals
 * (fever, the AI, weight lost) are not ticks and are left out: their rows say them.
 */
const SIGNAL = /^(?:Sốt cao|Sốt|Hơi sốt) .*°C$|^AI |^Sụt .* kg$/;

export const splitSigns = (
  text: string | null | undefined,
  labels: readonly string[],
): { signs: string[]; others: string[] } => {
  const signs: string[] = [];
  const others: string[] = [];
  if (!text) return { signs, others };
  const known = [...labels].sort((a, b) => b.length - a.length);
  for (const part of text.split(' · ')) {
    if (SIGNAL.test(part.trim())) continue;
    let rest = part.trim();
    while (rest) {
      const label = known.find((l) => rest === l || rest.startsWith(`${l}, `));
      if (label) {
        signs.push(label);
        rest = rest.slice(label.length).replace(/^,\s*/, '');
        continue;
      }
      const cut = rest.indexOf(', ');
      others.push(cut < 0 ? rest : rest.slice(0, cut));
      rest = cut < 0 ? '' : rest.slice(cut + 2);
    }
  }
  return { signs, others };
};
