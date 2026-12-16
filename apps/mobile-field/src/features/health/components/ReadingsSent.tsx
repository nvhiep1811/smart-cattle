import { readingNumber as one } from '@/i18n/fieldNumber';
import { useLingui } from '@lingui/react/macro';
import { useQuery } from '@tanstack/react-query';
import { Image } from 'expo-image';
import { Scale, ShieldAlert, Thermometer } from 'lucide-react-native';
import { ScrollView, Text, View } from 'react-native';
import { stepPhotos } from '@/api/acceptance.api';
import { scanImageUrl } from '@/api/cattle.api';
import type { Readings, SkinScan } from '@/api/readings.api';
import { Group, GroupRow, GroupTitle, type TileTone } from '@/components/ui';
import { API_URL } from '@/config';
import { useProfile } from '@/features/auth';
import { useProtectedImage } from '@/hooks';
import { colors } from '@/theme/colors';
import { iosText, MAX_SCALE, useDesign } from '@/theme/responsive';
import { useHealthSigns } from '../hooks';
import { ConditionGroup } from './ConditionGroup';
import { ALL_MAX } from './SkinPile';

const ORIGIN = API_URL.replace(/\/api\/v1$/, '');

/**
 * Cập nhật thông số as it was sent, read only and laid out like the form: SỐ ĐO (with the weight against the one
 * before), DA (every photo of the pile, the AI's read on its scans), TÌNH TRẠNG, the note, and for urgent readings what
 * the worker chose. A part not given (readings sent before the full check) shows "—".
 */
export function ReadingsSent({ readings, taskId }: { readings: Readings; taskId: string }) {
  const { t: tr } = useLingui();
  const { u } = useDesign();
  const { farmId } = useProfile();
  const signs = useHealthSigns();
  const photos = useQuery({
    queryKey: ['step-photos', farmId, taskId],
    queryFn: () => stepPhotos(farmId, taskId),
    enabled: !!farmId,
  });
  const r = readings;
  const plain = photos.data?.find((p) => p.index === 0)?.files ?? [];
  const scans = r.scans.length ? r.scans : r.scan ? [r.scan] : [];
  const gain =
    r.weightKg != null && r.lastWeightKg != null
      ? Math.round((r.weightKg - r.lastWeightKg) * 10) / 10
      : null;
  const tempTone: TileTone =
    r.temperature == null ? 'plain' : r.temperature >= 39.5 ? 'danger' : 'brand';
  const value = (text: string) => (
    <Text
      maxFontSizeMultiplier={MAX_SCALE}
      style={[iosText(u, 'body'), { color: colors.ink, fontVariant: ['tabular-nums'] }]}
    >
      {text}
    </Text>
  );

  return (
    <>
      <View>
        <GroupTitle>{tr`SỐ ĐO`}</GroupTitle>
        <Group>
          <GroupRow
            icon={Thermometer}
            tone={tempTone}
            title={tr`Nhiệt`}
            sub={
              r.temperature == null
                ? null
                : r.temperature >= 40
                  ? tr`Sốt cao`
                  : r.temperature >= 39.5
                    ? tr`Sốt`
                    : tr`Bình thường`
            }
            subColor={tempTone === 'danger' ? colors.danger : colors.brandInk}
            right={value(r.temperature == null ? '—' : `${one(r.temperature)} °C`)}
          />
          <GroupRow
            icon={Scale}
            title={tr`Cân`}
            sub={
              gain != null
                ? tr`${gain >= 0 ? '+' : '−'}${one(Math.abs(gain))} kg so với lần trước`
                : null
            }
            subColor={gain != null && gain < 0 ? colors.danger : colors.brandInk}
            right={value(r.weightKg == null ? '—' : `${one(r.weightKg)} kg`)}
          />
        </Group>
      </View>

      <View>
        <GroupTitle
          right={
            <Text
              maxFontSizeMultiplier={MAX_SCALE}
              style={[
                iosText(u, 'footnote'),
                { color: colors.inkMuted, fontVariant: ['tabular-nums'] },
              ]}
            >
              {`${scans.length + plain.length}/${ALL_MAX}`}
            </Text>
          }
        >
          {tr`DA`}
        </GroupTitle>
        {scans.length + plain.length > 0 ? (
          <ScrollView
            horizontal
            showsHorizontalScrollIndicator={false}
            contentContainerStyle={{ gap: u(10) }}
          >
            {scans.map((s) => (
              <Thumb key={s.id} url={scanImageUrl(s.id, 480)} scan={s} />
            ))}
            {plain.map((f) => (
              <Thumb key={f.id} url={`${ORIGIN}${f.downloadPath}`} />
            ))}
          </ScrollView>
        ) : (
          <Group>
            <GroupRow title={tr`Chưa có ảnh`} chevron={false} />
          </Group>
        )}
      </View>

      <ConditionGroup
        signs={signs.data ?? []}
        value={{ well: r.healthy === true, signs: r.signs, extra: r.otherSigns }}
        onChange={() => undefined}
        maxExtra={0}
        disabled
        flagged={r.healthy === false}
      />

      {r.note ? (
        <View>
          <GroupTitle>{tr`GHI CHÚ`}</GroupTitle>
          <Group>
            <GroupRow title={r.note} chevron={false} />
          </Group>
        </View>
      ) : null}

      {r.choice ? (
        <View>
          <GroupTitle>{tr`KHẨN`}</GroupTitle>
          <Group>
            <GroupRow
              icon={ShieldAlert}
              tone="danger"
              title={r.choice === 'SEND' ? tr`Đã tách ngay` : tr`Không gửi`}
              sub={
                r.choice === 'SEND'
                  ? r.separated?.mode === 'IN_PLACE'
                    ? tr`Tại chỗ`
                    : (r.separated?.barnName ?? null)
                  : r.reason
              }
              chevron={false}
            />
          </Group>
        </View>
      ) : null}
    </>
  );
}

/** One photo of the pile, read with the person's token; an AI scan carries its read and how sure the AI was. */
function Thumb({ url, scan }: { url: string; scan?: SkinScan }) {
  const { u } = useDesign();
  const image = useProtectedImage(url);
  const lsd = scan?.label === 'LSD';
  return (
    <View
      style={{
        width: u(96),
        height: u(96),
        borderRadius: u(14),
        overflow: 'hidden',
        backgroundColor: colors.line,
      }}
    >
      {image.uri ? (
        <Image
          source={{ uri: image.uri }}
          contentFit="cover"
          style={{ width: '100%', height: '100%' }}
        />
      ) : null}
      {scan ? (
        <View
          style={{
            position: 'absolute',
            left: u(6),
            bottom: u(6),
            flexDirection: 'row',
            alignItems: 'center',
            gap: u(4),
            paddingHorizontal: u(7),
            height: u(22),
            borderRadius: u(11),
            backgroundColor: 'rgba(17,20,18,0.62)',
          }}
        >
          <View
            style={{
              width: u(7),
              height: u(7),
              borderRadius: u(4),
              backgroundColor: lsd ? colors.danger : colors.mint,
            }}
          />
          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            style={{
              fontSize: u(12),
              fontWeight: '600',
              color: '#fff',
              fontVariant: ['tabular-nums'],
            }}
          >
            {`AI ${Math.round(scan.confidence)}%`}
          </Text>
        </View>
      ) : null}
    </View>
  );
}
