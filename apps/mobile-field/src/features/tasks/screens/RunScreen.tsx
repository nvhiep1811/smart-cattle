import { ActivityIndicator, View } from 'react-native';
import { colors } from '@/theme/colors';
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
  const { spec } = useTaskRun(id);
  const cows = useTargets(id);
  if (!spec || cows.isLoading)
    return (
      <View
        style={{
          flex: 1,
          alignItems: 'center',
          justifyContent: 'center',
          backgroundColor: colors.ground,
        }}
      >
        <ActivityIndicator color={colors.brand} />
      </View>
    );
  if (spec.taskType === 'feed') return <FeedRunScreen id={id} />;
  // Tiêm phòng as the catalogue gives it: the vial's label, then every cow in one step.
  if (vaccByCow(spec)) return <VaccRunScreen id={id} />;
  if (PHOTO_KINDS.includes(spec.taskType))
    return <PhotoRunScreen id={id} kind={spec.taskType as 'bath' | 'hoof'} />;
  if (CHECK_KINDS.includes(spec.taskType))
    return <CheckRunScreen id={id} kind={spec.taskType as Exclude<CheckKind, 'bath' | 'hoof'>} />;
  return runStep(spec.evidence) && (cows.data?.length ?? 0) > 0 ? (
    <CowRunScreen id={id} />
  ) : (
    <StepRunScreen id={id} />
  );
}
