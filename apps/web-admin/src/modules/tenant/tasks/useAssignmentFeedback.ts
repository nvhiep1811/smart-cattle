import { useLayoutEffect, useRef, useState } from 'react';
import { createFeedback, forBoard, handOutBatch } from './assignmentFeedback';

export function useAssignmentFeedback(farmId: string | null, date: string) {
  const [feedback, setFeedback] = useState(() => createFeedback(farmId, date));
  const { scope } = feedback;
  if (scope.farmId !== farmId || scope.date !== date) {
    setFeedback(createFeedback(farmId, date));
  }

  const active = useRef<typeof scope | null>(null);
  useLayoutEffect(() => {
    active.current = scope;
    return () => {
      active.current = null;
    };
  }, [scope]);

  return {
    ...feedback,
    busyAs: (key: string) => (busy: boolean) => setFeedback(forBoard(scope, { key, busy })),
    errorAs: (key: string) => (error: string) => setFeedback(forBoard(scope, { key, error })),
    runBatch: <T>(rows: T[], assign: (row: T) => Promise<void>) =>
      handOutBatch(
        rows,
        assign,
        () => active.current === scope,
        (bulk) => setFeedback(forBoard(scope, { bulk })),
      ),
  };
}
