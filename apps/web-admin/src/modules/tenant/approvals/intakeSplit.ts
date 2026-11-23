import { useLingui } from '@lingui/react/macro';
import type { IntakeOrder } from '@/api/tenant/intake';
import { useTaskIntake } from '@/hooks/queries/tenant/useIntake';
import { barnShort } from '@/modules/tenant/tasks/taskLabels';

/** Where the cows went, for the accept button: "9 Chuồng G, 1 Cách ly". */
export function intakeSplit(order: IntakeOrder | undefined, isolationWord: string): string {
  if (!order) return '';
  const by = new Map<string, number>();
  for (const l of order.lines) {
    const name = l.isolation ? isolationWord : barnShort(l.barnName ?? order.barnName);
    by.set(name, (by.get(name) ?? 0) + 1);
  }
  return [...by.entries()]
    .sort((a, b) => b[1] - a[1])
    .map(([name, n]) => `${n} ${name}`)
    .join(', ');
}

export const useIntakeSplit = (taskId: string) => {
  const { t } = useLingui();
  return intakeSplit(useTaskIntake(taskId).data, t`Cách ly`);
};

/** How many cows the intake brings in, for the accept button. */
export const useIntakeHead = (taskId: string) => useTaskIntake(taskId).data?.lines.length ?? 0;
