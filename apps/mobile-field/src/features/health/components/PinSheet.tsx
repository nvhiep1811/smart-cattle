import { useLingui } from '@lingui/react/macro';
import { Image } from 'expo-image';
import { useRef, useState, type ComponentRef } from 'react';
import { Pressable, Text, View } from 'react-native';
import { PrimaryButton, Segmented, Sheet } from '@/components/ui';
import { colors } from '@/theme/colors';
import { MAX_SCALE, useDesign } from '@/theme/responsive';
import { selectionFeedback } from '@/utils/motion';
import { pinAt, SIDE_LABEL, type Pin, type Side } from '../utils/skinSet';

/** A side photo to pin on; its size when known (taken here), else read as it loads. */
export type SidePicture = { uri: string; width?: number; height?: number };

/**
 * Where a close-up is taken: the worker picks a side already photographed and taps the spot on its photo, shown whole
 * so the tap is a point of the photo itself (pinAt). Then the close-up is taken (or, for one carried from the AI tab,
 * the pin is only saved).
 */
export function PinSheet({
  open,
  sides,
  pictureOf,
  start,
  closeUp = null,
  action,
  onDone,
  onClose,
}: {
  open: boolean;
  /** The sides photographed, in the set's order. */
  sides: Side[];
  pictureOf: (side: Side) => SidePicture | null;
  start: { side: Side; pin: Pin } | null;
  /** The AI close-up being placed, shown above the side photos. */
  closeUp?: string | null;
  action: string;
  onDone: (side: Side, pin: Pin) => void;
  onClose: () => void;
}) {
  const { t: tr } = useLingui();
  const { u } = useDesign();
  const [side, setSide] = useState<Side | null>(start?.side ?? sides[0] ?? null);
  const [pin, setPin] = useState<Pin | null>(start?.pin ?? null);
  const [box, setBox] = useState<{ width: number; height: number } | null>(null);
  const frame = useRef<ComponentRef<typeof Pressable>>(null);
  // Open again (another close-up): it starts where it was asked to.
  const [opened, setOpened] = useState(open);
  if (open !== opened) {
    setOpened(open);
    if (open) {
      setSide(start?.side ?? sides[0] ?? null);
      setPin(start?.pin ?? null);
    }
  }
  const picture = side ? pictureOf(side) : null;
  const [loaded, setLoaded] = useState<number | null>(null);
  const aspect =
    picture?.width && picture.height ? picture.width / picture.height : (loaded ?? 4 / 3);
  const dot = u(22);

  return (
    <Sheet
      open={open}
      onClose={onClose}
      title={tr`AI nghi bệnh: chỗ này ở đâu trên con bò?`}
      description={tr`Chọn mặt, chạm đúng chỗ vừa chụp cận`}
    >
      <View style={{ gap: u(14) }}>
        {closeUp && (
          <Image
            key={closeUp}
            source={{ uri: closeUp }}
            accessibilityLabel={tr`Ảnh AI cận da vừa chụp`}
            style={{ width: u(64), height: u(64), borderRadius: u(10), alignSelf: 'center' }}
            contentFit="cover"
          />
        )}
        {sides.length > 1 && side && (
          <Segmented
            label={tr`Mặt của ảnh cận`}
            options={sides.map((s) => ({ key: s, label: SIDE_LABEL[s] }))}
            value={side}
            onChange={(s) => {
              setSide(s);
              setPin(null);
            }}
          />
        )}
        {picture && (
          <Pressable
            accessibilityRole="button"
            accessibilityLabel={tr`Ảnh mặt ${side ? SIDE_LABEL[side].toLowerCase() : ''}, chạm để ghim`}
            onLayout={(e) =>
              setBox({ width: e.nativeEvent.layout.width, height: e.nativeEvent.layout.height })
            }
            ref={frame}
            onPress={(e) => {
              // Where the tap fell on the page, less where the photo stands on it: the same on a phone and the web
              // (whose press events carry no locationX).
              const { pageX, pageY } = e.nativeEvent;
              frame.current?.measureInWindow((left, top, width, height) => {
                const at = pinAt(pageX - left, pageY - top, width, height);
                if (!at) return;
                selectionFeedback();
                setPin(at);
              });
            }}
            style={{
              width: '100%',
              aspectRatio: aspect,
              borderRadius: u(12),
              overflow: 'hidden',
              backgroundColor: colors.fill,
            }}
          >
            <Image
              key={picture.uri}
              source={{ uri: picture.uri }}
              style={{ width: '100%', height: '100%' }}
              contentFit="fill"
              onLoad={(e) =>
                e.source.width && e.source.height && setLoaded(e.source.width / e.source.height)
              }
            />
            {pin && box && (
              <View
                pointerEvents="none"
                style={{
                  position: 'absolute',
                  left: pin.x * box.width - dot / 2,
                  top: pin.y * box.height - dot / 2,
                  width: dot,
                  height: dot,
                  borderRadius: dot / 2,
                  borderWidth: 3,
                  borderColor: '#fff',
                  backgroundColor: colors.brand,
                }}
              />
            )}
          </Pressable>
        )}
        {!pin && (
          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            style={{ fontSize: u(13), color: colors.inkMuted, textAlign: 'center' }}
          >
            {tr`Chạm vào ảnh để đánh dấu vị trí`}
          </Text>
        )}
        <PrimaryButton
          label={action}
          disabled={!side || !pin}
          onPress={() => side && pin && onDone(side, pin)}
        />
      </View>
    </Sheet>
  );
}
