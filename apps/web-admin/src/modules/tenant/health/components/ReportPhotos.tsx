import React from 'react';
import { useReportPhotos } from '@/hooks/queries/tenant/useHealthCases';
import { StepPhotoStrip } from '@/modules/tenant/approvals/components/StepPhotoStrip';

/** The photos a worker took with a report, under its line in the case log; opened large on click. */
export const ReportPhotos: React.FC<{ recordId: string }> = ({ recordId }) => {
  const photos = useReportPhotos(recordId);
  if (!photos.data?.length) return null;
  return (
    <div className="-ml-[60px] mt-1">
      <StepPhotoStrip files={photos.data.map((p) => ({ ...p, state: 'BOUND' as const }))} />
    </div>
  );
};
