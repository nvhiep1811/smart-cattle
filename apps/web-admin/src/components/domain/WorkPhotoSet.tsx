import { useLingui } from '@lingui/react/macro';
import React from 'react';
import { useTaskIntake } from '@/hooks/queries/tenant/useIntake';
import { useStepPhotos, useTaskReadings } from '@/hooks/queries/tenant/useTaskReviews';
import { PhotoPile } from './PhotoPile';
import { intakeShots, readingsShots } from './skinShots';

/**
 * The one photo set of a piece of work about a cow, as it was sent: a "Cập nhật thông số" or the cow's line of an
 * intake, each its skin set (sides, then AI close-ups; skinShots). Nothing while loading or when the work kept none.
 */
export const WorkPhotoSet: React.FC<{
  taskId: string;
  source: 'READINGS' | 'INTAKE';
  /** The cow, for an intake's set (an intake brings many). */
  cattleId?: string;
  code: string;
  compact?: boolean;
  /** The compact pile's count beside it. */
  counted?: boolean;
}> = ({ taskId, source, cattleId, code, compact = false, counted = true }) =>
  source === 'INTAKE' ? (
    <IntakeSet
      taskId={taskId}
      cattleId={cattleId}
      code={code}
      compact={compact}
      counted={counted}
    />
  ) : (
    <ReadingsSet taskId={taskId} code={code} compact={compact} counted={counted} />
  );

const ReadingsSet: React.FC<{
  taskId: string;
  code: string;
  compact: boolean;
  counted: boolean;
}> = ({ taskId, code, compact, counted }) => {
  const { t } = useLingui();
  const readings = useTaskReadings(taskId);
  const photos = useStepPhotos(taskId);
  const shots = readingsShots(readings.data, photos.data?.find((p) => p.index === 0)?.files ?? []);
  return (
    <PhotoPile
      shots={shots}
      title={t`${code} · Cập nhật thông số`}
      compact={compact}
      counted={counted}
    />
  );
};

const IntakeSet: React.FC<{
  taskId: string;
  cattleId?: string;
  code: string;
  compact: boolean;
  counted: boolean;
}> = ({ taskId, cattleId, code, compact, counted }) => {
  const { t } = useLingui();
  const intake = useTaskIntake(taskId);
  const line = intake.data?.lines.find((l) => l.cattleId === cattleId);
  const shots = intakeShots(line?.scans ?? []);
  return (
    <PhotoPile shots={shots} title={t`${code} · Nhập trại`} compact={compact} counted={counted} />
  );
};
