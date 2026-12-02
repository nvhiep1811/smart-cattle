/**
 * Tasks Feature Public API
 * Cổng giao tiếp duy nhất (Public Gateway) của feature `tasks`.
 * Chỉ xuất các màn hình, hook và kiểu dữ liệu được phép dùng từ bên ngoài;
 * không rò rỉ utils hay components nội bộ.
 */

export { HomeScreen } from './screens/HomeScreen';
export { TaskRunScreen } from './screens/TaskRunScreen';
export { RunScreen } from './screens/RunScreen';
export { IntakeRunScreen } from './screens/IntakeRunScreen';
export { MonthScreen } from './screens/MonthScreen';
export { HistoryScreen } from './screens/HistoryScreen';
export { useWorkTasks } from './hooks';
export { AppTopBar } from './components/AppTopBar';
export { SmartMascotBubble } from './components/SmartMascotBubble';
export { TagScanner } from './components/TagScanner';
export { useMascotReminder } from './utils/mascotBridge';
export { mascotBubbleAllowedForPath, mascotVisibleForPath } from './utils/mascotDock';
export { EvidenceCamera } from './components/EvidenceCamera';
export { PhotoSheet } from './components/PhotoSheet';
export { MAX_PHOTOS, StackedPhotos } from './components/StackedPhotos';
export { uploadStepPhoto } from './utils/stepPhotoUpload';
export {
  clearTaskEvidence,
  keepCowPhoto,
  markStepPhotoFailed,
  markStepPhotoSent,
} from './utils/evidencePhotos';
export type {
  DailyTaskItem,
  ActiveShiftTask,
  DayWeather,
  EvidenceAction,
  EvidenceKind,
  TaskGroup,
  TaskGroupKey,
} from './types';
