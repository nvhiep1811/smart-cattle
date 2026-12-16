import { useLingui } from '@lingui/react/macro';
import * as ImagePicker from 'expo-image-picker';
import { Camera, Check, House, ShieldPlus, Warehouse } from 'lucide-react-native';
import { Image, Platform, Pressable, Text } from 'react-native';
import type { Photo } from '@/api/scan.api';
import { Group, GroupRow, Sheet } from '@/components/ui';
import { colors } from '@/theme/colors';
import { MAX_SCALE, useDesign } from '@/theme/responsive';
import type { Place } from '../utils/separation';

const ICON = { here: House, isolation: ShieldPlus, empty: Warehouse } as const;

/**
 * The photo of the cow where it was taken, from the camera only (not the library): on the phone its camera, in a
 * browser the camera the file input opens. Null when cancelled or the camera is refused.
 */
export async function takeProof(): Promise<Photo | null> {
  if (Platform.OS !== 'web') {
    const allowed = await ImagePicker.requestCameraPermissionsAsync();
    if (!allowed.granted) return null;
  }
  const res = await ImagePicker.launchCameraAsync({
    mediaTypes: ['images'],
    quality: 0.7,
    cameraType: ImagePicker.CameraType.back,
  });
  const a = res.canceled ? null : res.assets[0];
  return a ? { uri: a.uri, width: a.width, height: a.height } : null;
}

/** The places to take the cow to, the chosen one ticked: an icon and a name, an isolation barn's room as a number. */
export function PlaceList({
  places,
  chosen,
  onPick,
}: {
  places: Place[];
  chosen: string;
  onPick: (key: string) => void;
}) {
  const { t: tr } = useLingui();
  const { u } = useDesign();
  return (
    <Group>
      {places.map((p) => (
        <GroupRow
          key={p.key}
          icon={ICON[p.kind]}
          tone={p.kind === 'isolation' ? 'brand' : 'plain'}
          title={p.name}
          sub={p.room != null ? tr`còn ${p.room}` : null}
          chevron={false}
          onPress={() => onPick(p.key)}
          accessibilityLabel={p.room != null ? tr`${p.name}, còn ${p.room} chỗ` : p.name}
          right={
            chosen === p.key ? (
              <Check size={u(20)} strokeWidth={2.6} color={colors.brand} />
            ) : undefined
          }
        />
      ))}
    </Group>
  );
}

/** The bottom sheet the "Tách sang" row opens. */
export function PlaceSheet({
  open,
  places,
  chosen,
  onPick,
  onClose,
}: {
  open: boolean;
  places: Place[];
  chosen: string;
  onPick: (key: string) => void;
  onClose: () => void;
}) {
  const { t: tr } = useLingui();
  return (
    <Sheet open={open} onClose={onClose} title={tr`Tách sang`}>
      <PlaceList
        places={places}
        chosen={chosen}
        onPick={(key) => {
          onPick(key);
          onClose();
        }}
      />
    </Sheet>
  );
}

/** "Tách sang": the place chosen, opening the list. */
export function PlaceRow({ place, onPress }: { place: Place; onPress: () => void }) {
  const { t: tr } = useLingui();
  const { u } = useDesign();
  return (
    <GroupRow
      icon={ICON[place.kind]}
      tone={place.kind === 'here' ? 'plain' : 'brand'}
      title={tr`Tách sang`}
      onPress={onPress}
      accessibilityLabel={tr`Tách sang ${place.name}`}
      right={
        <Text
          numberOfLines={1}
          maxFontSizeMultiplier={MAX_SCALE}
          style={{ maxWidth: u(150), fontSize: u(17), fontWeight: '400', color: colors.inkMuted }}
        >
          {place.short}
        </Text>
      }
    />
  );
}

/** "Ảnh minh chứng": the photo of the cow where it now stands, or the camera to take it; tapping the photo retakes. */
export function ProofRow({ proof, onTake }: { proof: Photo | null; onTake: () => void }) {
  const { t: tr } = useLingui();
  const { u } = useDesign();
  return (
    <GroupRow
      leading={
        proof ? (
          <Image
            source={{ uri: proof.uri }}
            style={{
              width: u(44),
              height: u(44),
              borderRadius: u(10),
              backgroundColor: colors.fill,
            }}
          />
        ) : undefined
      }
      icon={proof ? undefined : Camera}
      tone={proof ? undefined : 'danger'}
      title={tr`Ảnh minh chứng`}
      onPress={proof ? onTake : undefined}
      accessibilityLabel={proof ? tr`Chụp lại ảnh minh chứng` : undefined}
      chevron={false}
      right={
        proof ? undefined : (
          <Pressable
            accessibilityRole="button"
            accessibilityLabel={tr`Chụp ảnh minh chứng`}
            hitSlop={6}
            onPress={onTake}
            style={{
              height: u(36),
              paddingHorizontal: u(14),
              borderRadius: u(18),
              flexDirection: 'row',
              alignItems: 'center',
              gap: u(6),
              backgroundColor: colors.danger,
            }}
          >
            <Camera size={u(17)} strokeWidth={2.2} color="#fff" />
            <Text
              maxFontSizeMultiplier={MAX_SCALE}
              style={{ fontSize: u(15), fontWeight: '600', color: '#fff' }}
            >
              {tr`Chụp`}
            </Text>
          </Pressable>
        )
      }
    />
  );
}
