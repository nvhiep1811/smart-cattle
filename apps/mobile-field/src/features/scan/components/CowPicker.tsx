import { useQuery } from '@tanstack/react-query';
import { Check, Search, X } from 'lucide-react-native';
import { useState } from 'react';
import {
  ActivityIndicator,
  FlatList,
  KeyboardAvoidingView,
  Modal,
  Platform,
  Pressable,
  Text,
  TextInput,
  View,
} from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { colors, MAX_SCALE, type, useDesign } from '@/theme';
import { listCattle, type Cow } from '@/api/cattle.api';

/** Bottom sheet listing the farm's active cattle; search filters by ear tag. */
export function CowPicker({
  farmId,
  open,
  selectedId,
  onPick,
  onClose,
}: {
  farmId: string;
  open: boolean;
  selectedId: string | null;
  onPick: (cow: Cow) => void;
  onClose: () => void;
}) {
  const { u } = useDesign();
  const insets = useSafeAreaInsets();
  const [search, setSearch] = useState('');
  const cattle = useQuery({
    queryKey: ['scan-cattle', farmId, search.trim()],
    queryFn: () => listCattle(farmId, search),
    enabled: open,
    staleTime: 60_000,
  });

  return (
    <Modal visible={open} transparent animationType="slide" onRequestClose={onClose}>
      <KeyboardAvoidingView
        behavior={Platform.OS === 'ios' ? 'padding' : undefined}
        style={{ flex: 1, justifyContent: 'flex-end', backgroundColor: 'rgba(0,0,0,0.45)' }}
      >
        <Pressable accessibilityLabel="Đóng" onPress={onClose} style={{ flex: 1 }} />
        <View
          style={{
            maxHeight: '78%',
            backgroundColor: '#fff',
            borderTopLeftRadius: u(24),
            borderTopRightRadius: u(24),
            paddingTop: u(10),
            paddingBottom: insets.bottom + u(8),
          }}
        >
          <View
            style={{
              alignSelf: 'center',
              width: 40,
              height: 5,
              borderRadius: 3,
              backgroundColor: '#d9ded9',
            }}
          />
          <View
            style={{
              flexDirection: 'row',
              alignItems: 'center',
              paddingHorizontal: u(20),
              paddingTop: u(12),
            }}
          >
            <Text
              accessibilityRole="header"
              maxFontSizeMultiplier={MAX_SCALE}
              style={[type(u, 20, 24), { flex: 1, fontWeight: '500', color: colors.ink }]}
            >
              Quét da cho con nào?
            </Text>
            <Pressable
              accessibilityRole="button"
              accessibilityLabel="Đóng"
              onPress={onClose}
              style={{ width: 44, height: 44, alignItems: 'center', justifyContent: 'center' }}
            >
              <X size={u(22)} strokeWidth={2} color={colors.inkMuted} />
            </Pressable>
          </View>
          <View
            style={{
              flexDirection: 'row',
              alignItems: 'center',
              gap: u(8),
              marginHorizontal: u(20),
              marginTop: u(6),
              marginBottom: u(8),
              height: 48,
              paddingHorizontal: u(14),
              borderRadius: u(14),
              backgroundColor: colors.field,
            }}
          >
            <Search size={u(18)} strokeWidth={2} color={colors.inkSoft} />
            <TextInput
              accessibilityLabel="Tìm số tai"
              value={search}
              onChangeText={setSearch}
              placeholder="Tìm số tai, ví dụ SC-26001"
              placeholderTextColor="#a1a1aa"
              autoCapitalize="characters"
              autoCorrect={false}
              maxFontSizeMultiplier={MAX_SCALE}
              style={{ flex: 1, fontSize: u(17), color: colors.ink, paddingVertical: 0 }}
            />
          </View>

          {cattle.isLoading ? (
            <ActivityIndicator style={{ marginVertical: u(28) }} color={colors.brand} />
          ) : cattle.isError ? (
            <Text style={[type(u, 15, 20), { margin: u(20), color: colors.danger }]}>
              Không tải được danh sách bò. Kéo xuống để thử lại.
            </Text>
          ) : (
            <FlatList
              data={cattle.data ?? []}
              keyExtractor={(c) => c.id}
              keyboardShouldPersistTaps="handled"
              refreshing={cattle.isFetching}
              onRefresh={() => void cattle.refetch()}
              ListEmptyComponent={
                <Text
                  maxFontSizeMultiplier={MAX_SCALE}
                  style={[type(u, 15, 20), { margin: u(20), color: colors.inkMuted }]}
                >
                  Không có con bò nào khớp.
                </Text>
              }
              renderItem={({ item }) => {
                const selected = item.id === selectedId;
                return (
                  <Pressable
                    accessibilityRole="button"
                    accessibilityState={{ selected }}
                    onPress={() => onPick(item)}
                    style={{
                      flexDirection: 'row',
                      alignItems: 'center',
                      gap: u(12),
                      minHeight: 56,
                      paddingHorizontal: u(20),
                      backgroundColor: selected ? colors.brandSoft : '#fff',
                    }}
                  >
                    <View
                      style={{
                        paddingHorizontal: u(10),
                        height: u(28),
                        borderRadius: u(14),
                        justifyContent: 'center',
                        backgroundColor: '#facc15',
                      }}
                    >
                      <Text
                        maxFontSizeMultiplier={MAX_SCALE}
                        style={{ fontSize: u(15), fontWeight: '600', color: '#1c1917' }}
                      >
                        {item.code}
                      </Text>
                    </View>
                    <Text
                      numberOfLines={1}
                      maxFontSizeMultiplier={MAX_SCALE}
                      style={[type(u, 15, 20), { flex: 1, color: colors.inkMuted }]}
                    >
                      {item.breed ?? 'Chưa rõ giống'}
                    </Text>
                    {selected && <Check size={u(20)} strokeWidth={2.4} color={colors.brand} />}
                  </Pressable>
                );
              }}
            />
          )}
        </View>
      </KeyboardAvoidingView>
    </Modal>
  );
}
