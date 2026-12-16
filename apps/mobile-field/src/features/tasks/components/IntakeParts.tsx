import { fieldDecimal } from '@/i18n/fieldNumber';
import { useLingui } from '@lingui/react/macro';
import { Image } from 'expo-image';
import { Check, House, ShieldAlert, X } from 'lucide-react-native';
import { type ReactNode } from 'react';
import { Pressable, Text, View } from 'react-native';
import {
  intakeScanImageUrl,
  type IntakeBarn,
  type IntakeLine,
  type IntakeScan,
} from '@/api/intake.api';
import { useProtectedImage } from '@/hooks';
import { colors } from '@/theme/colors';
import { MAX_SCALE, useDesign } from '@/theme/responsive';
import { aiScans, cowVerdict, retakeReason, scanVerdict, type Verdict } from '../utils/intakeRun';

/** Photos taken on this phone, by scan id, shown at once without a download. */
export type LocalPhotos = Record<string, string>;

const tint: Record<Verdict, string> = {
  lsd: colors.danger,
  retake: colors.warning,
  unsure: colors.warning,
  clear: colors.brand,
};

/** What the AI said of one photo, in the person's words: a title and a line, never a diagnosis. */
export function useSkinWords() {
  const { t } = useLingui();
  return (scan: IntakeScan) => {
    const v = scanVerdict(scan);
    if (v === 'lsd')
      return {
        v,
        short: t`Nghi LSD`,
        title: t`Nghi viêm da nổi cục`,
        body: t`Thấy nốt sần nổi trên da. Nên gọi thú y xem trực tiếp.`,
      };
    if (v === 'retake') {
      const why = retakeReason(scan);
      return {
        v,
        short: t`Ảnh mờ`,
        title: t`Ảnh chưa rõ`,
        body:
          why === 'dark'
            ? t`Ảnh tối, chụp lại chỗ đủ sáng.`
            : why === 'bright'
              ? t`Ảnh bị chói, tránh nắng gắt rồi chụp lại.`
              : why === 'small'
                ? t`Ảnh quá xa, chụp gần vùng da hơn.`
                : t`Ảnh bị mờ, giữ yên tay và chụp gần hơn.`,
      };
    }
    if (v === 'unsure')
      return {
        v,
        short: t`Chưa chắc`,
        title: t`AI chưa chắc`,
        body: t`Chụp thêm một ảnh khác góc cho rõ.`,
      };
    return {
      v,
      short: t`Không nốt`,
      title: t`Không thấy nốt`,
      body: t`Không thấy nốt sần kiểu viêm da nổi cục. Ảnh rõ, đủ sáng.`,
    };
  };
}

/** One scan's photo: the one just taken, else read from the server with the person's token. */
export function ScanPhoto({
  scan,
  local,
  size,
  radius,
  dot,
}: {
  scan: IntakeScan;
  local: LocalPhotos;
  size: number | '100%';
  radius: number;
  dot?: boolean;
}) {
  const { u } = useDesign();
  // The photo just taken on this phone, else the server's, read through the app's one line and kept.
  const mine = local[scan.id];
  // Small squares read a 160 thumbnail; a big one shows the 480 thumbnail at once and the whole photo once read.
  const big = size === '100%' || size > 96;
  const quick = useProtectedImage(mine ? null : intakeScanImageUrl(scan.id, big ? 480 : 160));
  const whole = useProtectedImage(mine || !big ? null : intakeScanImageUrl(scan.id));
  const uri = mine ?? whole.uri ?? quick.uri;
  const source = uri ? { uri } : null;
  return (
    <View style={{ width: size, height: size, borderRadius: radius, backgroundColor: colors.line }}>
      {source ? (
        <Image
          source={source}
          contentFit="cover"
          style={{ width: '100%', height: '100%', borderRadius: radius }}
        />
      ) : null}
      {dot && scan.kind === 'AI' ? (
        <View
          style={{
            position: 'absolute',
            right: -u(3),
            bottom: -u(3),
            width: u(12),
            height: u(12),
            borderRadius: u(6),
            borderWidth: 2,
            borderColor: colors.surface,
            backgroundColor: tint[scanVerdict(scan)],
          }}
        />
      ) : null}
    </View>
  );
}

/**
 * A sheet over the run (canvas: the header and the tab bar stay): a dimmed ground under the top bar and a panel from
 * the bottom with a grab handle, a title and a close button.
 */
export function Panel({
  title,
  aside,
  top,
  onClose,
  children,
  footer,
}: {
  title: string;
  aside?: ReactNode;
  top: number;
  onClose: () => void;
  children: ReactNode;
  footer?: ReactNode;
}) {
  const { t } = useLingui();
  const { u } = useDesign();
  return (
    <View style={{ position: 'absolute', left: 0, right: 0, top: 0, bottom: 0 }}>
      <Pressable
        accessibilityRole="button"
        accessibilityLabel={t`Đóng`}
        onPress={onClose}
        style={{
          position: 'absolute',
          left: 0,
          right: 0,
          top: 0,
          bottom: 0,
          backgroundColor: colors.scrim,
        }}
      />
      <View
        accessibilityViewIsModal
        style={{
          position: 'absolute',
          left: 0,
          right: 0,
          bottom: 0,
          top,
          borderTopLeftRadius: u(16),
          borderTopRightRadius: u(16),
          backgroundColor: colors.surface,
        }}
      >
        <View style={{ alignItems: 'center', paddingTop: u(8) }}>
          <View
            style={{
              width: u(36),
              height: u(5),
              borderRadius: 3,
              backgroundColor: colors.lineStrong,
            }}
          />
        </View>
        <View
          style={{
            flexDirection: 'row',
            alignItems: 'center',
            gap: u(10),
            paddingHorizontal: u(16),
            paddingVertical: u(10),
          }}
        >
          <Text
            accessibilityRole="header"
            maxFontSizeMultiplier={MAX_SCALE}
            style={{
              flex: 1,
              fontSize: u(20),
              fontWeight: '700',
              letterSpacing: -0.3,
              color: colors.ink,
            }}
          >
            {title}
          </Text>
          {aside}
          <Pressable
            accessibilityRole="button"
            accessibilityLabel={t`Đóng`}
            onPress={onClose}
            hitSlop={8}
            style={{
              width: u(32),
              height: u(32),
              borderRadius: u(16),
              backgroundColor: colors.fill,
              alignItems: 'center',
              justifyContent: 'center',
            }}
          >
            <X size={u(16)} color={colors.inkMuted} strokeWidth={2.4} />
          </Pressable>
        </View>
        <View style={{ flex: 1, minHeight: 0 }}>{children}</View>
        {footer ? (
          <View
            style={{
              padding: u(12),
              paddingHorizontal: u(16),
              borderTopWidth: 1,
              borderTopColor: colors.line,
            }}
          >
            {footer}
          </View>
        ) : null}
      </View>
    </View>
  );
}

/** A recorded cow as one row: its photo with the AI's dot, numbers, barn, and the AI's words on the skin. */
export function CowRow({
  line,
  local,
  first,
  onPress,
}: {
  line: IntakeLine;
  local: LocalPhotos;
  first: boolean;
  onPress: () => void;
}) {
  const { t } = useLingui();
  const { u } = useDesign();
  const words = useSkinWords();
  const worst = cowVerdict(line.scans);
  // The AI scan that speaks for the cow; a plain photo is only shown, never read as a verdict.
  const judged = aiScans(line.scans).find((s) => scanVerdict(s) === worst) ?? null;
  const shown = judged ?? line.scans[0];
  const said = judged ? words(judged) : null;
  const num = (n: number | null) => (n == null ? '—' : fieldDecimal(n));
  const state = line.healthy === false ? t`Có triệu chứng` : t`Khoẻ`;
  const tag = line.earTagCode ?? t`con chưa có số`;
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={t`Sửa ${tag}`}
      onPress={onPress}
      style={{
        flexDirection: 'row',
        gap: u(12),
        paddingVertical: u(10),
        paddingHorizontal: u(12),
        borderTopWidth: first ? 0 : 1,
        borderTopColor: colors.line,
      }}
    >
      {shown ? (
        <ScanPhoto scan={shown} local={local} size={u(44)} radius={u(10)} dot />
      ) : (
        <View
          style={{ width: u(44), height: u(44), borderRadius: u(10), backgroundColor: colors.line }}
        />
      )}
      <View style={{ flex: 1, minWidth: 0, gap: u(2) }}>
        <View style={{ flexDirection: 'row', alignItems: 'baseline', gap: u(8) }}>
          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            style={{ fontSize: u(15), fontWeight: '600', color: colors.ink }}
          >
            {line.earTagCode ?? t`Chưa có số`}
          </Text>
          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            style={{
              marginLeft: 'auto',
              fontSize: u(13),
              fontWeight: '600',
              color: line.healthy === false || line.isolation ? colors.danger : colors.brandInk,
            }}
          >
            {state}
          </Text>
        </View>
        <Text
          maxFontSizeMultiplier={MAX_SCALE}
          numberOfLines={1}
          style={{ fontSize: u(13), color: colors.inkMuted }}
        >
          {`${num(line.weightKg)} kg · ${num(line.temperature)} °C · ${line.barnName ?? ''}`}
        </Text>
        {said ? (
          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            numberOfLines={1}
            style={{ fontSize: u(12), color: colors.ink }}
          >
            <Text style={{ fontWeight: '700', color: tint[said.v] }}>{said.title}</Text>
            {` · ${said.body}`}
          </Text>
        ) : (
          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            style={{ fontSize: u(12), color: colors.warning, fontWeight: '600' }}
          >
            {t`Chưa quét da`}
          </Text>
        )}
      </View>
    </Pressable>
  );
}

/** Chuồng: the order's barn (its lot) or isolation, nothing else (canvas board 2c). */
export function BarnMenu({
  top,
  barns,
  lotName,
  selected,
  onPick,
  onClose,
}: {
  top: number;
  barns: IntakeBarn[];
  lotName: string | null;
  selected: string | null;
  onPick: (id: string) => void;
  onClose: () => void;
}) {
  const { t } = useLingui();
  const { u } = useDesign();
  return (
    <View style={{ position: 'absolute', left: 0, right: 0, top: 0, bottom: 0 }}>
      <Pressable
        accessibilityRole="button"
        accessibilityLabel={t`Đóng`}
        onPress={onClose}
        style={{
          position: 'absolute',
          left: 0,
          right: 0,
          top: 0,
          bottom: 0,
          backgroundColor: 'rgba(17,20,18,0.12)',
        }}
      />
      <View
        accessibilityRole="menu"
        style={{
          position: 'absolute',
          right: u(28),
          top,
          width: u(270),
          padding: u(6),
          borderRadius: u(14),
          backgroundColor: colors.surface,
          shadowColor: '#000',
          shadowOpacity: 0.25,
          shadowRadius: 20,
          shadowOffset: { width: 0, height: 10 },
          elevation: 12,
        }}
      >
        {barns.map((b, i) => {
          const { name, free } = b;
          const on = b.id === selected;
          const full = b.isolation && b.free <= 0 && !on;
          return (
            <Pressable
              key={b.id}
              accessibilityRole="menuitem"
              accessibilityState={{ selected: on, disabled: full }}
              disabled={full}
              onPress={() => onPick(b.id)}
              style={{
                flexDirection: 'row',
                alignItems: 'center',
                gap: u(12),
                padding: u(10),
                borderRadius: u(10),
                marginTop: i === 0 ? 0 : u(2),
                backgroundColor: on ? (b.isolation ? '#fdf2f4' : colors.brandSoft) : 'transparent',
                opacity: full ? 0.45 : 1,
              }}
            >
              <View
                style={{
                  width: u(32),
                  height: u(32),
                  borderRadius: u(9),
                  backgroundColor: b.isolation ? colors.dangerSoft : colors.fill,
                  alignItems: 'center',
                  justifyContent: 'center',
                }}
              >
                {b.isolation ? (
                  <ShieldAlert size={u(18)} color={colors.danger} />
                ) : (
                  <House size={u(18)} color={colors.inkMuted} />
                )}
              </View>
              <View style={{ flex: 1 }}>
                <Text
                  maxFontSizeMultiplier={MAX_SCALE}
                  style={{
                    fontSize: u(15),
                    fontWeight: '600',
                    color: b.isolation ? colors.danger : colors.ink,
                  }}
                >
                  {b.isolation ? t`Cách ly · ${name}` : name}
                </Text>
                <Text
                  maxFontSizeMultiplier={MAX_SCALE}
                  style={{ fontSize: u(12), color: colors.inkMuted }}
                >
                  {b.isolation ? t`còn ${free} chỗ` : (lotName ?? t`lô mới`)}
                </Text>
              </View>
              {on ? (
                <Check
                  size={u(18)}
                  color={b.isolation ? colors.danger : colors.brand}
                  strokeWidth={2.8}
                />
              ) : null}
            </Pressable>
          );
        })}
      </View>
    </View>
  );
}
