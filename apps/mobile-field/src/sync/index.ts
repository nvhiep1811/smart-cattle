/**
 * Working with no signal. The only door into sync/ for the rest of the app:
 *   storage/  — where the phone keeps things (SQLite; the browser's storage on the web build)
 *   snapshot/ — the whole farm downloaded once after sign-in
 *   outbox/   — work done with no signal, sent later under its first key
 *   cache/    — the screens' last answers, shown again when the app opens with no signal
 *   network/  — whether the server answers; drives the query client's online state
 */

export type { KeyValueStorage, QueryStore } from './storage/types';
export { kvStorage, queryStore } from './storage/offlineDb';

export {
  localStore,
  LocalStore,
  StagingSession,
  type StoreData,
  type EntityMap,
} from './snapshot/localStore';
export { useFirstSync, type Counts } from './snapshot/useFirstSync';
export {
  registerDevice,
  startSnapshot,
  readSnapshotPage,
  type EntityType,
  type SnapshotItem,
  type SnapshotPage,
} from './snapshot/api';

export {
  Outbox,
  sendOrQueue,
  isOffline,
  isRetryable,
  localStamp,
  type OutboxItem,
  type OutboxKind,
  type FlushResult,
} from './outbox/outbox';
export { outbox, flushOutbox, setOutboxFlusher } from './outbox/outboxStore';
export { useOutbox } from './outbox/useOutbox';

export { keepQueriesOffline, keptOffline, toStored } from './cache/offlineCache';

export {
  noteAnswer,
  noteFailure,
  retryRead,
  useOnline,
  watchConnectivity,
} from './network/connectivity';
