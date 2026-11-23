import { ActivityIndicator, View } from 'react-native';
import { colors } from '@/theme/colors';
import { useTaskRun } from '../hooks';
import { CHECK_KINDS, type CheckKind } from '../utils/checkRun';
import { CheckRunScreen } from './CheckRunScreen';
import { CowRunScreen } from './CowRunScreen';
import { FeedRunScreen } from './FeedRunScreen';

/**
 * Work done step by step on its own screen: a feeding in three steps (FeedRunScreen); Kiểm tra đàn, Cập nhật thông số
 * of some cows or a lot and Cân & giao bò go cow by cow with their own readings (CheckRunScreen); the rest type one
 * value a cow (CowRunScreen).
 */
export function RunScreen({ id }: { id: string }) {
  const { spec } = useTaskRun(id);
  if (!spec)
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
  return CHECK_KINDS.includes(spec.taskType) ? (
    <CheckRunScreen id={id} kind={spec.taskType as CheckKind} />
  ) : (
    <CowRunScreen id={id} />
  );
}
