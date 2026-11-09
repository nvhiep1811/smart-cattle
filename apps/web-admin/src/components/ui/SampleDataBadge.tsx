import { useLingui } from '@lingui/react/macro';
import React from 'react';
import { FlaskConical } from 'lucide-react';

// Marks numbers that come from sample fixtures while the backend endpoint is not available.
export const SampleDataBadge: React.FC = () => {
  const { t } = useLingui();
  return (
    <span
      title={t`Backend chưa có API cho khối này; số liệu chỉ để minh họa.`}
      className="inline-flex items-center gap-1 px-2 py-0.5 rounded-full border border-dashed border-warning/60 bg-warning/5 text-[11px] leading-4 font-bold text-warning whitespace-nowrap"
    >
      <FlaskConical className="w-3 h-3" aria-hidden="true" />
      {t`Dữ liệu mẫu`}
    </span>
  );
};
