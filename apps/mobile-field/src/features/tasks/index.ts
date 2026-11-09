/**
 * Tasks Feature Public API
 * Cổng giao tiếp duy nhất (Public Gateway) của feature `tasks`.
 * Chỉ xuất các màn hình, hook và kiểu dữ liệu được phép dùng từ bên ngoài;
 * không rò rỉ utils hay components nội bộ.
 */

export { HomeScreen } from './screens/HomeScreen';
export { TaskRunScreen } from './screens/TaskRunScreen';
export { CowRunScreen } from './screens/CowRunScreen';
export { useWorkTasks } from './hooks';
export { TaskHeader } from './components/TaskHeader';
export { EvidenceCamera } from './components/EvidenceCamera';
export type {
  DailyTaskItem,
  ActiveShiftTask,
  DayWeather,
  EvidenceAction,
  EvidenceKind,
  TaskGroup,
  TaskGroupKey,
} from './types';
