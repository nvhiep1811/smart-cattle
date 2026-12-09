import type { TaskSpec } from '../../../api/acceptance.api';

/** Cached batches may contain null slots. Newer valid rows override older ones by task ID. */
export function indexTaskSpecs(
  ...batches: (readonly (TaskSpec | null)[])[]
): Map<string, TaskSpec> {
  const indexed = new Map<string, TaskSpec>();
  for (const batch of batches) {
    for (const spec of batch) {
      if (spec?.workTaskId) indexed.set(spec.workTaskId, spec);
    }
  }
  return indexed;
}
