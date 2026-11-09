import { memo } from 'react';
import { Text, View } from 'react-native';
import { CalendarCheck, Clock } from 'lucide-react-native';
import { colors, useDesign } from '@/constants';

export const ProfileShiftSummary = memo(function ProfileShiftSummary() {
  const { u } = useDesign();

  return (
    <View
      style={{
        backgroundColor: '#f6f8f6',
        borderRadius: u(20),
        padding: u(16),
        gap: u(12),
      }}
    >
      <Text
        style={{
          fontSize: u(12),
          fontWeight: '700',
          color: '#6b716d',
          textTransform: 'uppercase',
        }}
      >
        Ca trực & Công nhật
      </Text>

      <View style={{ flexDirection: 'row', gap: u(12) }}>
        <View
          style={{
            flex: 1,
            backgroundColor: '#ffffff',
            borderRadius: u(16),
            padding: u(14),
            borderWidth: 1,
            borderColor: '#e8ece8',
          }}
        >
          <View style={{ flexDirection: 'row', alignItems: 'center', gap: u(6) }}>
            <Clock size={u(16)} color={colors.brand} />
            <Text style={{ fontSize: u(12), color: '#6b716d' }}>Ca hôm nay</Text>
          </View>
          <Text
            style={{
              fontSize: u(16),
              fontWeight: '800',
              color: '#111412',
              marginTop: u(4),
            }}
          >
            06:00 - 18:00
          </Text>
          <Text
            style={{
              fontSize: u(11),
              color: '#16a34a',
              fontWeight: '600',
              marginTop: u(2),
            }}
          >
            Ca Ngày (Đang trực)
          </Text>
        </View>

        <View
          style={{
            flex: 1,
            backgroundColor: '#ffffff',
            borderRadius: u(16),
            padding: u(14),
            borderWidth: 1,
            borderColor: '#e8ece8',
          }}
        >
          <View style={{ flexDirection: 'row', alignItems: 'center', gap: u(6) }}>
            <CalendarCheck size={u(16)} color={colors.brand} />
            <Text style={{ fontSize: u(12), color: '#6b716d' }}>Tháng này</Text>
          </View>
          <Text
            style={{
              fontSize: u(16),
              fontWeight: '800',
              color: '#111412',
              marginTop: u(4),
            }}
          >
            22/26 công
          </Text>
          <Text style={{ fontSize: u(11), color: '#6b716d', marginTop: u(2) }}>
            Đạt 85% kế hoạch
          </Text>
        </View>
      </View>
    </View>
  );
});

