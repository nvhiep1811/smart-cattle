import type { LogEntry } from '../components/DevLogViewer';

export function createLogEntry(
  type: LogEntry['type'],
  message: string,
  details?: unknown,
): LogEntry {
  return {
    id: Math.random().toString(36).substring(2, 9),
    timestamp: new Date().toLocaleTimeString('vi-VN'),
    type,
    message,
    details: details
      ? typeof details === 'string'
        ? details
        : JSON.stringify(details, null, 2)
      : undefined,
  };
}

