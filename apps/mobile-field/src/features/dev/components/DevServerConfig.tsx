import React from 'react';
import { View, Text, TextInput } from 'react-native';

interface Props {
  serverUrl: string;
  onChangeServerUrl: (url: string) => void;
}

export function DevServerConfig({ serverUrl, onChangeServerUrl }: Props) {
  return (
    <View className="bg-white p-4 rounded-2xl border border-emerald-200 shadow-sm gap-2">
      <Text className="text-xs font-semibold text-slate-600 mb-1">📡 Server API Endpoint:</Text>
      <TextInput
        className="bg-slate-50 text-slate-950 p-2.5 rounded-xl text-xs border border-slate-200 placeholder:text-slate-400"
        value={serverUrl}
        onChangeText={onChangeServerUrl}
        placeholder="http://192.168.1.x:8080/api/v1"
        autoCapitalize="none"
        autoCorrect={false}
      />
    </View>
  );
}
