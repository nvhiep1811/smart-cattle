import { memo } from 'react';
import { Text, View } from 'react-native';
import { Image } from 'expo-image';
import { MAX_SCALE, useDesign } from '@/constants';

interface AuthBrandHeaderProps {
  title: string;
  subtitle?: string;
}

export const AuthBrandHeader = memo(function AuthBrandHeader({
  title,
  subtitle,
}: AuthBrandHeaderProps) {
  const { u } = useDesign();

  return (
    <View style={{ alignItems: 'center', marginBottom: u(24) }}>
      <Image
        source={require('@/assets/images/icon.png')}
        style={{ width: u(64), height: u(64), borderRadius: u(16), marginBottom: u(12) }}
        contentFit="cover"
      />
      <Text
        maxFontSizeMultiplier={MAX_SCALE}
        style={{
          fontSize: u(24),
          fontWeight: '800',
          color: '#111412',
          letterSpacing: -0.5,
          textAlign: 'center',
        }}
      >
        {title}
      </Text>
      {subtitle ? (
        <Text
          maxFontSizeMultiplier={MAX_SCALE}
          style={{
            fontSize: u(14),
            color: '#6b716d',
            marginTop: u(4),
            textAlign: 'center',
          }}
        >
          {subtitle}
        </Text>
      ) : null}
    </View>
  );
});

