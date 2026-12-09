import { useLingui } from '@lingui/react/macro';
import { useQuery } from '@tanstack/react-query';
import { Check, Search, X } from 'lucide-react-native';
import { useEffect, useState } from 'react';
import {
  ActivityIndicator,
  BackHandler,
  FlatList,
  Keyboard,
  Modal,
  Platform,
  Pressable,
  StyleSheet,
  Text,
  TextInput,
  View,
} from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { KeyboardAwareView } from '@/components/ui';
import { InlineRetryButton } from '@/components/ui/InlineRetryButton';
import { colors, MAX_SCALE, type, useDesign } from '@/theme';
import { listCattle, type Cow } from '@/api/cattle.api';
import { listReadState } from '@/lib/listReadState';

/** Bottom sheet listing the farm's active cattle; search filters by ear tag with 300ms debounce. */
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
  const { t } = useLingui();
  const { u } = useDesign();
  const insets = useSafeAreaInsets();
  const [search, setSearch] = useState('');
  const [debounced, setDebounced] = useState('');
  const inline = Platform.OS === 'android';

  useEffect(() => {
    const id = setTimeout(() => setDebounced(search.trim()), 300);
    return () => clearTimeout(id);
  }, [search]);

  useEffect(() => {
    if (!inline || !open) return;
    const back = BackHandler.addEventListener('hardwareBackPress', () => {
      if (Keyboard.isVisible()) Keyboard.dismiss();
      else onClose();
      return true;
    });
    return () => back.remove();
  }, [inline, open, onClose]);

  const cattle = useQuery({
    queryKey: ['scan-cattle', farmId, debounced],
    queryFn: () => listCattle(farmId, debounced),
    enabled: open,
    staleTime: 60_000,
  });
  const status = listReadState(cattle);

  if (!open) return null;

  const sheet = (
    <KeyboardAwareView
      style={[
        { flex: 1, justifyContent: 'flex-end', backgroundColor: 'rgba(0,0,0,0.45)' },
        // Android's separate Dialog window does not share the camera screen's IME insets.
        inline && StyleSheet.absoluteFill,
      ]}
    >
      <Pressable
        accessibilityLabel={t`Đóng`}
        onPress={onClose}
        style={{ position: 'absolute', top: 0, right: 0, bottom: 0, left: 0 }}
      />
      <View
        accessibilityViewIsModal
        onStartShouldSetResponder={() => true}
        style={{
          maxHeight: '82%',
          backgroundColor: '#fff',
          borderTopLeftRadius: u(24),
          borderTopRightRadius: u(24),
          paddingTop: u(10),
          paddingBottom: Math.max(insets.bottom, 16) + u(8),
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
            {t`Quét da cho con nào?`}
          </Text>
          <Pressable
            accessibilityRole="button"
            accessibilityLabel={t`Đóng`}
            onPress={onClose}
            style={{ width: 48, height: 48, alignItems: 'center', justifyContent: 'center' }}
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
            minHeight: 48,
            paddingVertical: u(6),
            paddingHorizontal: u(14),
            borderRadius: u(14),
            backgroundColor: colors.field,
          }}
        >
          <Search size={u(18)} strokeWidth={2} color={colors.inkSoft} />
          <TextInput
            accessibilityLabel={t`Tìm mã tai`}
            value={search}
            onChangeText={setSearch}
            placeholder={t`Tìm mã tai`}
            placeholderTextColor="#71717a"
            autoCapitalize="characters"
            autoCorrect={false}
            maxFontSizeMultiplier={MAX_SCALE}
            style={{
              flex: 1,
              fontSize: u(17),
              color: colors.ink,
              paddingVertical: 0,
              includeFontPadding: false,
            }}
          />
          {search.length > 0 ? (
            <Pressable
              accessibilityRole="button"
              accessibilityLabel={t`Xoá từ khoá`}
              onPress={() => setSearch('')}
              hitSlop={8}
            >
              <X size={u(18)} color={colors.inkMuted} />
            </Pressable>
          ) : null}
        </View>

        {status === 'loading' ? (
          <ActivityIndicator style={{ marginVertical: u(28) }} color={colors.brand} />
        ) : status === 'offline' || status === 'error' ? (
          <View style={{ padding: u(20), gap: u(12) }}>
            <Text
              accessibilityLiveRegion="polite"
              maxFontSizeMultiplier={MAX_SCALE}
              style={[type(u, 15, 20), { color: colors.inkMuted }]}
            >
              {status === 'offline'
                ? t`Kết nối mạng để tải danh sách bò.`
                : t`Chưa tải được danh sách bò.`}
            </Text>
            {status === 'error' ? (
              <InlineRetryButton
                loading={cattle.isFetching}
                onPress={() => void cattle.refetch({ cancelRefetch: false })}
              />
            ) : null}
          </View>
        ) : (
          <FlatList
            data={cattle.data ?? []}
            keyExtractor={(c) => c.id}
            keyboardShouldPersistTaps="handled"
            keyboardDismissMode={Platform.OS === 'ios' ? 'interactive' : 'on-drag'}
            refreshing={cattle.isFetching}
            onRefresh={() => void cattle.refetch()}
            ListEmptyComponent={
              <Text
                maxFontSizeMultiplier={MAX_SCALE}
                style={[type(u, 15, 20), { margin: u(20), color: colors.inkMuted }]}
              >
                {debounced ? t`Không có con bò nào khớp.` : t`Chưa có bò để quét.`}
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
                      minHeight: u(28),
                      paddingVertical: u(3),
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
                    {item.breed ?? t`Chưa rõ giống`}
                  </Text>
                  {selected && <Check size={u(20)} strokeWidth={2.4} color={colors.brand} />}
                </Pressable>
              );
            }}
          />
        )}
      </View>
    </KeyboardAwareView>
  );

  return inline ? (
    sheet
  ) : (
    <Modal
      visible={open}
      transparent
      animationType="slide"
      onRequestClose={onClose}
      statusBarTranslucent
      navigationBarTranslucent
    >
      {sheet}
    </Modal>
  );
}
