import { useLingui } from '@lingui/react/macro';
import { router } from 'expo-router';
import { ScrollView, View } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';
import { ScreenHeader } from '@/components/ui';
import { colors } from '@/theme/colors';
import { WorkDataNotice } from '../components/WorkDataNotice';
import { useTaskRun } from '../hooks';
import { useTargets } from '../hooks/useTargets';
import { CHECK_KINDS, PHOTO_KINDS, type CheckKind, vaccByCow } from '../utils/checkRun';
import { runStep } from '../utils/cowRun';
import { CheckRunScreen } from './CheckRunScreen';
import { CowRunScreen } from './CowRunScreen';
import { FeedRunScreen } from './FeedRunScreen';
import { PhotoRunScreen } from './PhotoRunScreen';
import { StepRunScreen } from './StepRunScreen';
import { VaccRunScreen } from './VaccRunScreen';

/**
 * Work done on its own screen: a feeding in three steps (FeedRunScreen); Kiểm tra đàn, Cập nhật thông số of some cows
 * or a lot and Cân & giao bò go cow by cow with their own readings (CheckRunScreen); work with one value to type a cow,
 * given for cows, goes cow by cow (CowRunScreen); everything else goes step by step (StepRunScreen) — never the cow
 * list for work that has none.
 */
export function RunScreen({ id }: { id: string }) {
  const { t } = useLingui();
  const { task, spec, isLoading, isReadPaused, refetchRunData } = useTaskRun(id);
  const cows = useTargets(id);
  if (!task || !spec || !cows.data)
    return (
      <View style={{ flex: 1, backgroundColor: colors.ground }}>
        <ScreenHeader
          compact
          title={t`Công việc`}
          back={() => (router.canGoBack() ? router.back() : router.replace('/home'))}
        />
        <ScrollView contentContainerStyle={{ flexGrow: 1, justifyContent: 'center' }}>
          <WorkDataNotice
            status={
              isReadPaused || cows.fetchStatus === 'paused'
                ? 'offline'
                : isLoading || cows.isFetching
                  ? 'loading'
                  : 'error'
            }
            onRetry={() => void Promise.all([refetchRunData(), cows.refetch()])}
          />
        </ScrollView>
      </View>
    );
  let content;
  if (spec.taskType === 'feed') content = <FeedRunScreen id={id} />;
  else if (vaccByCow(spec)) content = <VaccRunScreen id={id} />;
  else if (PHOTO_KINDS.includes(spec.taskType))
    content = <PhotoRunScreen id={id} kind={spec.taskType as 'bath' | 'hoof'} />;
  else if (CHECK_KINDS.includes(spec.taskType))
    content = (
      <CheckRunScreen id={id} kind={spec.taskType as Exclude<CheckKind, 'bath' | 'hoof'>} />
    );
  else if (runStep(spec.evidence) && cows.data.length > 0) content = <CowRunScreen id={id} />;
  else content = <StepRunScreen id={id} />;

  return (
    <SafeAreaView
      edges={['top', 'left', 'right']}
      style={{ flex: 1, backgroundColor: colors.ground }}
    >
      {content}
    </SafeAreaView>
  );
}
