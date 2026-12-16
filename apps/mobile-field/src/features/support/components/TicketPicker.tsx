import { useLingui } from '@lingui/react/macro';
import { Image, Pressable, Text, View } from 'react-native';
import { Camera, ImagePlus, FileText, X } from 'lucide-react-native';
import { MAX_FILES } from '@smartcattle/support-core';
import { colors, useDesign } from '@/theme';
import type { useTicketFiles } from '../utils/attachments';

export function TicketPicker({
  uploads,
  expanded = true,
  disabled,
}: {
  uploads: ReturnType<typeof useTicketFiles>;
  expanded?: boolean;
  disabled: boolean;
}) {
  const { t: tr } = useLingui();
  const { u } = useDesign();

  const { files, busy, error } = uploads;
  return (
    <View style={{ gap: u(6) }}>
      {files.length > 0 && (
        <View style={{ flexDirection: 'row', flexWrap: 'wrap', gap: u(6) }}>
          {files.map((f) => (
            <Pressable
              key={f.key}
              disabled={disabled || busy}
              accessibilityRole="button"
              accessibilityLabel={tr`Bỏ tệp ${f.name}`}
              onPress={() => uploads.remove(f)}
              style={{
                flexDirection: 'row',
                alignItems: 'center',
                gap: u(6),
                maxWidth: '100%',
                padding: u(6),
                minHeight: 44,
                borderRadius: u(10),
                backgroundColor: colors.line,
              }}
            >
              {f.type === 'application/pdf' ? (
                <Text numberOfLines={1} style={{ flexShrink: 1, color: colors.ink }}>
                  {f.name}
                </Text>
              ) : (
                <Image
                  style={{ width: u(40), height: u(40), borderRadius: u(6) }}
                  source={{ uri: f.source }}
                />
              )}
              <X size={u(16)} color={colors.ink} />
            </Pressable>
          ))}
        </View>
      )}
      {error && (
        <Text accessibilityRole="alert" style={{ color: colors.danger }}>
          {error}
        </Text>
      )}

      {expanded && files.length < MAX_FILES && (
        <View style={{ flexDirection: 'row', alignItems: 'center', flexWrap: 'wrap', gap: u(8) }}>
          {(
            [
              ['library', ImagePlus, tr`Chọn ảnh`],
              ['camera', Camera, tr`Chụp ảnh`],
              ['pdf', FileText, tr`Chọn PDF`],
            ] as const
          ).map(([key, Icon, label]) => (
            <Pressable
              key={key}
              accessibilityRole="button"
              accessibilityLabel={label}
              disabled={busy || disabled}
              onPress={() => void uploads.pick(key)}
              style={{
                minHeight: 44,
                minWidth: 44,
                borderRadius: u(12),
                borderWidth: 1,
                borderColor: colors.lineStrong,
                alignItems: 'center',
                justifyContent: 'center',
              }}
            >
              <Icon size={u(20)} color={colors.brandDeep} />
            </Pressable>
          ))}
          <Text style={{ flex: 1, minWidth: u(86), fontSize: u(12), color: colors.inkMuted }}>
            {tr`Tối đa 5 tệp · Ảnh 5 MB, PDF 10 MB`}
          </Text>
        </View>
      )}
      {busy && (
        <Text accessibilityLiveRegion="polite" style={{ color: colors.inkMuted }}>
          {tr`Đang xử lý tệp…`}
        </Text>
      )}
    </View>
  );
}
