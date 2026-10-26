import React from 'react';
import { View, Text, ScrollView, TouchableOpacity } from 'react-native';

export interface LogEntry {
  id: string;
  timestamp: string;
  type: 'info' | 'success' | 'error' | 'request';
  message: string;
  details?: unknown;
}

interface DevLogViewerProps {
  logs: LogEntry[];
  onClear: () => void;
}

export function DevLogViewer({ logs, onClear }: DevLogViewerProps) {
  return (
    <View className="bg-slate-900 rounded-2xl p-4 h-80 mt-1 gap-2">
      <View className="flex-row justify-between items-center pb-2 border-b border-slate-800">
        <Text className="text-xs font-bold text-green-400">📡 Mobile Realtime Logs</Text>
        <TouchableOpacity onPress={onClear}>
          <Text className="text-[11px] text-slate-400">Xóa log</Text>
        </TouchableOpacity>
      </View>
      <ScrollView className="flex-1">
        {logs.length === 0 ? (
          <Text className="text-xs text-slate-500 text-center mt-8">
            Chưa có log. Thực hiện Đăng nhập / Đăng xuất để theo dõi.
          </Text>
        ) : (
          logs.map((log) => (
            <View key={log.id} className="mb-2 p-2 rounded-md bg-white/[0.04]">
              <Text className="text-[11px] text-slate-200 font-mono">
                [{log.timestamp}] {log.type.toUpperCase()}: {log.message}
              </Text>
              {Boolean(log.details) && (
                <Text className="text-[10px] text-emerald-200 mt-1 font-mono">
                  {typeof log.details === 'string'
                    ? log.details
                    : JSON.stringify(log.details, null, 2)}
                </Text>
              )}
            </View>
          ))
        )}
      </ScrollView>
    </View>
  );
}
