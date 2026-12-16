import { useLingui } from '@lingui/react/macro';
import { Link, Stack } from 'expo-router';
import { StyleSheet, Text, View } from 'react-native';
import { colors } from '@/constants/colors';

export default function NotFoundScreen() {
  const { t: tr } = useLingui();
  return (
    <>
      <Stack.Screen options={{ title: tr`Không tìm thấy trang` }} />
      <View style={styles.container}>
        <Text style={styles.title}>{tr`Trang không tồn tại.`}</Text>
        <Link href="/" style={styles.link}>
          <Text style={styles.linkText}>{tr`Quay lại màn hình chính`}</Text>
        </Link>
      </View>
    </>
  );
}

const styles = StyleSheet.create({
  container: {
    flex: 1,
    alignItems: 'center',
    justifyContent: 'center',
    padding: 20,
    backgroundColor: colors.ground,
  },
  title: {
    fontSize: 20,
    fontWeight: '600',
    color: colors.ink,
  },
  link: {
    marginTop: 15,
    paddingVertical: 15,
  },
  linkText: {
    fontSize: 14,
    color: colors.brand,
    fontWeight: '500',
  },
});
