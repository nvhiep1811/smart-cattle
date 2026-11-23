import { Image } from 'expo-image';
import { Pressable, Text, View } from 'react-native';
import { colors, MAX_SCALE, type, useDesign } from '@/theme';

interface SmartMascotBubbleProps {
  message?: string;
  badgeCount?: number;
  onPressMascot?: () => void;
  onPressBubble?: () => void;
}

export function SmartMascotBubble({
  message = 'Còn 9 con chưa tiêm ở Chuồng C',
  badgeCount = 1,
  onPressMascot,
  onPressBubble,
}: SmartMascotBubbleProps) {
  const { u } = useDesign();
  const mascotSize = u(60);

  return (
    <View
      style={{
        position: 'absolute',
        bottom: u(12),
        right: u(16),
        flexDirection: 'row',
        alignItems: 'center',
        gap: u(10),
        zIndex: 50,
      }}
    >
      {/* Contextual Speech Bubble */}
      {!!message && (
        <Pressable
          accessibilityRole="button"
          accessibilityLabel={`Gợi ý: ${message}`}
          hitSlop={6}
          onPress={onPressBubble}
          style={{
            maxWidth: u(220),
            backgroundColor: '#ffffff',
            borderRadius: u(20),
            paddingHorizontal: u(16),
            paddingVertical: u(10),
            shadowColor: '#000000',
            shadowOpacity: 0.12,
            shadowRadius: u(10),
            shadowOffset: { width: 0, height: u(3) },
            elevation: 5,
            borderWidth: 1,
            borderColor: '#f1f5f9',
          }}
        >
          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            style={[
              type(u, 13, 18),
              {
                fontWeight: '400',
                color: colors.ink,
              },
            ]}
          >
            {message}
          </Text>
        </Pressable>
      )}

      {/* Mascot Avatar with Notification Badge */}
      <Pressable
        accessibilityRole="button"
        accessibilityLabel="Trợ lý thông minh SmartCattle"
        hitSlop={8}
        onPress={onPressMascot}
        style={{
          width: mascotSize,
          height: mascotSize,
          borderRadius: mascotSize / 2,
          backgroundColor: '#0c4a34',
          alignItems: 'center',
          justifyContent: 'center',
          shadowColor: '#000000',
          shadowOpacity: 0.22,
          shadowRadius: u(10),
          shadowOffset: { width: 0, height: u(4) },
          elevation: 6,
          borderWidth: 2.5,
          borderColor: '#ffffff',
          overflow: 'visible',
        }}
      >
        <Image
          source={require('@/assets/images/onboarding/cow-sketch.png')}
          contentFit="cover"
          style={{
            width: mascotSize - u(6),
            height: mascotSize - u(6),
            borderRadius: (mascotSize - u(6)) / 2,
          }}
        />

        {/* Badge 1 */}
        {badgeCount > 0 && (
          <View
            style={{
              position: 'absolute',
              top: -u(2),
              right: -u(2),
              minWidth: u(18),
              height: u(18),
              borderRadius: u(9),
              backgroundColor: '#ef4444',
              alignItems: 'center',
              justifyContent: 'center',
              paddingHorizontal: u(4),
              borderWidth: 1.5,
              borderColor: '#ffffff',
            }}
          >
            <Text
              maxFontSizeMultiplier={MAX_SCALE}
              style={{
                fontSize: u(10),
                fontWeight: '600',
                color: '#ffffff',
              }}
            >
              {badgeCount}
            </Text>
          </View>
        )}
      </Pressable>
    </View>
  );
}
