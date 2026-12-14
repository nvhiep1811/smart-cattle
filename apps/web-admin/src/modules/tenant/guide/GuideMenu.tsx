import { useLingui } from '@lingui/react/macro';
import React from 'react';
import { BookOpen, CircleHelp, Route } from 'lucide-react';
import { ActionMenu } from '@/components/ui/ActionMenu';
import { useGuide } from './guideContext';
import { HELP_LABEL } from './guideSteps';

/** The header's help button: walk the whole portal again, or the page in front. */
export const GuideMenu: React.FC<{ triggerClassName: string }> = ({ triggerClassName }) => {
  const { t } = useLingui();
  const { startTour, startPage, hasPageGuide } = useGuide();
  return (
    <ActionMenu
      label={t(HELP_LABEL)}
      icon={CircleHelp}
      triggerClassName={triggerClassName}
      items={[
        { key: 'tour', label: t`Dạo một vòng`, icon: Route, onSelect: startTour, primary: true },
        {
          key: 'page',
          label: t`Hướng dẫn trang này`,
          icon: BookOpen,
          onSelect: startPage,
          disabled: !hasPageGuide,
        },
      ]}
    />
  );
};
