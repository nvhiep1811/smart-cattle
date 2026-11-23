import { useLingui } from '@lingui/react/macro';
import React, { useMemo, useState } from 'react';
import { ArrowRightLeft, History, Scale, Stethoscope, Syringe } from 'lucide-react';
import type { HistoryEvent } from '@/api/tenant/history';
import { HistoryLog } from '@/components/domain/HistoryLog';
import { FilterMenu } from '@/components/ui/FilterMenu';
import { PanelDrawer } from '@/components/ui/PanelDrawer';
import { useCowLog } from '@/hooks/queries/tenant/useLots';
import { CarePanelHeader } from '@/modules/tenant/lots/components/CareDayPanel';

// One cow's record as the owner audits it, in the portal's drawer: the green band, then every record newest first
// and captioned by month, each with its time, what happened, its detail and who recorded it (the same log as Đàn bò).

type Kind = 'ALL' | 'HEALTH' | 'WEIGH' | 'MOVE' | 'VACCINE';

const KINDS: Record<Exclude<Kind, 'ALL'>, HistoryEvent['kind'][]> = {
  HEALTH: ['TEMP', 'READINGS', 'REPORT', 'CASE', 'TREAT'],
  WEIGH: ['WEIGH', 'READINGS'],
  MOVE: ['INTAKE', 'JOIN', 'LEAVE', 'MOVE', 'SALE', 'EXIT'],
  VACCINE: ['VACCINE'],
};

export const CowHistorySheet: React.FC<{
  cattleId: string;
  code: string;
  /** Where the cow stands now, under the title. */
  place?: string;
  onClose: () => void;
}> = ({ cattleId, code, place, onClose }) => {
  const { t } = useLingui();
  const log = useCowLog(cattleId);
  const [kind, setKind] = useState<Kind>('ALL');
  const events = useMemo(
    () => (kind === 'ALL' ? log.data : log.data?.filter((e) => KINDS[kind].includes(e.kind))),
    [log.data, kind],
  );
  const count = (k: Exclude<Kind, 'ALL'>) =>
    log.data?.filter((e) => KINDS[k].includes(e.kind)).length ?? 0;
  const total = log.data?.length ?? 0;
  const label = t`Lịch sử ${code}`;

  return (
    <PanelDrawer label={label} onClose={onClose} width={480}>
      <CarePanelHeader
        tile={<History className="h-[22px] w-[22px]" aria-hidden />}
        title={code}
        sub={[t`Lịch sử`, place, log.data ? t`${total} ghi nhận` : null]
          .filter(Boolean)
          .join(' · ')}
        onClose={onClose}
        actions={
          <FilterMenu<Kind>
            variant="band"
            label={t`Lọc lịch sử`}
            value={kind}
            allKey="ALL"
            onChange={setKind}
            options={[
              { key: 'ALL', label: t`Tất cả`, icon: History, count: total },
              { key: 'HEALTH', label: t`Sức khoẻ`, icon: Stethoscope, count: count('HEALTH') },
              { key: 'WEIGH', label: t`Cân`, icon: Scale, count: count('WEIGH') },
              {
                key: 'MOVE',
                label: t`Chuyển, nhập, xuất`,
                icon: ArrowRightLeft,
                count: count('MOVE'),
              },
              { key: 'VACCINE', label: t`Tiêm`, icon: Syringe, count: count('VACCINE') },
            ]}
          />
        }
      />
      <div className="min-h-0 flex-1 overflow-y-auto bg-surface">
        <HistoryLog events={events} loading={log.isLoading} failed={log.isError} byMonth />
      </div>
    </PanelDrawer>
  );
};
