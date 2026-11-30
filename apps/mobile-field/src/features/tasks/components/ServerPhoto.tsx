import { ActivityIndicator, Image, View } from 'react-native';
import { stepPhotoUrl } from '@/api/acceptance.api';
import { useProtectedImage } from '@/hooks';
import { colors } from '@/theme/colors';

/** A photo the server holds (handed in, or taken on another phone), read with the person's token. */
export function ServerPhoto({ path }: { path: string }) {
  const image = useProtectedImage(stepPhotoUrl(path));
  return image.uri ? (
    <Image
      source={{ uri: image.uri }}
      style={{ width: '100%', height: '100%' }}
      resizeMode="cover"
    />
  ) : (
    <View style={{ flex: 1, alignItems: 'center', justifyContent: 'center' }}>
      {image.state === 'loading' ? <ActivityIndicator color={colors.brand} /> : null}
    </View>
  );
}
