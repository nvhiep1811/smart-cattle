import { useCallback, useState } from 'react';
import type { LogEntry } from '../components/DevLogViewer';
import { createLogEntry } from '../utils/devHelpers';

export function useDevConsoleLogs() {
  const [logs, setLogs] = useState<LogEntry[]>([]);

  const addLog = useCallback((type: LogEntry['type'], message: string, details?: unknown) => {
    const entry = createLogEntry(type, message, details);
    setLogs((prev) => [entry, ...prev]);
  }, []);

  const clearLogs = useCallback(() => {
    setLogs([]);
  }, []);

  return {
    logs,
    addLog,
    clearLogs,
  };
}

