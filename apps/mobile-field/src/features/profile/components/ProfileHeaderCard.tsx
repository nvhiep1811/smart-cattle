import { memo } from 'react';
import { Text, View } from 'react-native';
import { MapPin } from 'lucide-react-native';
import { colors, useDesign } from '@/constants';
import type { Profile } from '@/hooks/useAuth';
import { formatWorkerRole } from '../utils/profileHelpers';

interface ProfileHeaderCardProps {
  profile: Profile;
  initials: string;
}

export const ProfileHeaderCard = memo(function ProfileHeaderCard({
  profile,
  initials,
}: ProfileHeaderCardProps) {
  const { u } = useDesign();

  return (
    <View
      style={{
        backgroundColor: '#ffffff',
        borderRadius: u(22),
        padding: u(18),
        borderWidth: 1,
        borderColor: '#eef0ee',
        shadowColor: '#000000',
        shadowOpacity: 0.04,
        shadowRadius: u(10),
        elevation: 2,
        flexDirection: 'row',
        alignItems: 'center',
        gap: u(14),
      }}
    >
      <View
        style={{
          width: u(56),
          height: u(56),
          borderRadius: u(28),
          backgroundColor: colors.brand,
          alignItems: 'center',
          justifyContent: 'center',
        }}
      >
        <Text style={{ fontSize: u(20), fontWeight: '800', color: '#ffffff' }}>
          {initials}
        </Text>
      </View>

      <View style={{ flex: 1 }}>
        <Text style={{ fontSize: u(18), fontWeight: '800', color: '#111412' }}>
          {profile.displayName || profile.username}
        </Text>
        <Text style={{ fontSize: u(13), color: '#6b716d', marginTop: u(1) }}>
          {formatWorkerRole(profile.username)}
        </Text>
        <View
          style={{
            flexDirection: 'row',
            alignItems: 'center',
            gap: u(4),
            marginTop: u(6),
          }}
        >
          <MapPin size={u(13)} color={colors.brand} />
          <Text style={{ fontSize: u(12), fontWeight: '600', color: colors.brand }}>
            {profile.farmName || 'Nông trại SmartCattle'}
          </Text>
        </View>
      </View>
    </View>
  );
});

