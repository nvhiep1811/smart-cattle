import { t as ui } from '@lingui/core/macro';
import { useLingui } from '@lingui/react/macro';
import { Image } from 'expo-image';
import { Paperclip, RotateCcw, Sparkles } from 'lucide-react-native';
import { ActivityIndicator, Text, View } from 'react-native';
import Animated from 'react-native-reanimated';
import type { Photo, Preview } from '@/api/scan.api';
import { ConfidenceRing } from '@/components/ui';
import { resultCopy } from '@/features/scan';
import { colors, MAX_SCALE, type, useDesign } from '@/theme';
import { rise } from '@/utils/motion';

/**
 * One update's skin photos: five at most, AI scans and plain photos together (the server holds the same, V197); the
 * AI may read all five, and one AI scan at least is needed to send.
 */
export const ALL_MAX = 5;
export const AI_MAX = ALL_MAX;

/** One skin photo of the pile: taken for the AI (waiting, read, failed, or not readable) or only attached. */
export type Shot = {
  key: string;
  photo: Photo;
  ai: boolean;
  state: 'wait' | 'done' | 'error';
  preview: Preview | null;
  /** Taken for the AI but not readable by it ("Không phải da bò"): it goes along attached, and uses no AI turn. */
  out?: string | null;
};

/** The AI turns a pile has used: photos read, or being read. */
export const aiTaken = (shots: Shot[]) => shots.filter((s) => s.ai && !s.out).length;

/** Why the AI could not read a photo, in a few words; null when it may be tried again. */
export function unreadable(status: number, code: string | undefined): string | null {
  if (code === 'IMAGE_OUT_OF_SCOPE') return ui`Không phải da bò`;
  if (status === 422) return ui`Chưa rõ da bò`;
  if (status === 403) return ui`Không có quyền quét ảnh`;
  return null;
}

const DARK = 'rgba(17,20,18,0.62)';

/** What an AI photo says: its colour, a short label, and how sure. */
function verdict(shot: Shot) {
  const p = shot.preview;
  // The full reason is on the row and in the camera; the band only says the AI could not tell.
  if (shot.out) return { color: DARK, text: ui`Không rõ` };
  if (!p) return null;
  const bad = p.result.predictedLabel === 'LSD';
  return {
    color: bad ? colors.danger : colors.brandDeep,
    text: `${bad ? 'LSD' : ui`Không thấy nốt`} ${Math.round(p.result.confidence)}%`,
  };
}

/**
 * A photo of the pile. An AI photo wears what the AI made of it: a band across its foot (red LSD with the score,
 * green Khoẻ, grey when the AI could not read it), a spinner while it reads, a retry mark when it failed; on the small
 * cover, a sparkle in the verdict's colour. A plain photo only carries a clip.
 */
export function Face({ shot, detail }: { shot: Shot; detail?: boolean }) {
  const { u } = useDesign();
  const said = shot.ai ? verdict(shot) : null;
  return (
    <View style={{ flex: 1, backgroundColor: colors.fill }}>
      <Image source={{ uri: shot.photo.uri }} style={{ flex: 1 }} contentFit="cover" />
      {(shot.state === 'wait' || shot.state === 'error') && (
        <View
          style={{
            position: 'absolute',
            left: 0,
            right: 0,
            top: 0,
            bottom: 0,
            alignItems: 'center',
            justifyContent: 'center',
            backgroundColor: 'rgba(17,20,18,0.35)',
          }}
        >
          {shot.state === 'wait' ? (
            <ActivityIndicator color="#fff" size="small" />
          ) : (
            <RotateCcw size={u(detail ? 20 : 14)} strokeWidth={2.4} color="#fff" />
          )}
        </View>
      )}
      {detail && said && (
        <View
          style={{
            position: 'absolute',
            left: 0,
            right: 0,
            bottom: 0,
            height: u(24),
            flexDirection: 'row',
            alignItems: 'center',
            justifyContent: 'center',
            gap: u(4),
            backgroundColor: said.color,
          }}
        >
          <Sparkles size={u(11)} strokeWidth={2.4} color="#fff" />
          <Text
            numberOfLines={1}
            maxFontSizeMultiplier={MAX_SCALE}
            style={{
              fontSize: u(11),
              fontWeight: '600',
              color: '#fff',
              fontVariant: ['tabular-nums'],
            }}
          >
            {said.text}
          </Text>
        </View>
      )}
      {detail && !shot.ai && (
        <View
          style={{
            position: 'absolute',
            left: u(5),
            bottom: u(5),
            width: u(22),
            height: u(20),
            borderRadius: u(6),
            alignItems: 'center',
            justifyContent: 'center',
            backgroundColor: DARK,
          }}
        >
          <Paperclip size={u(12)} strokeWidth={2.4} color="#fff" />
        </View>
      )}
      {!detail && shot.ai && shot.state === 'done' && (
        <View
          style={{
            position: 'absolute',
            right: u(3),
            top: u(3),
            width: u(16),
            height: u(16),
            borderRadius: u(8),
            alignItems: 'center',
            justifyContent: 'center',
            backgroundColor: said?.color ?? DARK,
            borderWidth: 1.5,
            borderColor: '#fff',
          }}
        >
          <Sparkles size={u(9)} strokeWidth={2.6} color="#fff" />
        </View>
      )}
    </View>
  );
}

const GLASS = 'rgba(12,54,38,0.94)';
const TONE = { ok: colors.mint, alert: '#f5b45a' } as const;

/**
 * What the AI made of the photo just taken in the camera, as the AI tab shows it: its label, the verdict, how sure, and
 * what to do; while it reads, a line; when it could not read the photo, why.
 */
export function AiVerdict({ shot }: { shot: Shot }) {
  const { t: tr } = useLingui();
  const { u } = useDesign();
  const card = {
    marginHorizontal: u(14),
    padding: u(16),
    borderRadius: u(22),
    backgroundColor: GLASS,
  } as const;
  if (shot.state === 'wait' || shot.state === 'error' || shot.out || !shot.preview)
    return (
      <Animated.View
        key={`${shot.key}:${shot.state}`}
        entering={rise(0)}
        style={[card, { flexDirection: 'row', alignItems: 'center', gap: u(12) }]}
      >
        {shot.state === 'wait' ? (
          <ActivityIndicator color={colors.mint} />
        ) : (
          <Sparkles size={u(20)} strokeWidth={2.2} color={shot.out ? '#f5b45a' : '#fff'} />
        )}
        <Text
          maxFontSizeMultiplier={MAX_SCALE}
          style={[type(u, 17, 22), { flex: 1, color: '#fff' }]}
        >
          {shot.state === 'wait'
            ? tr`AI đang xem da…`
            : shot.out
              ? tr`${shot.out}. Chụp gần, rõ vùng da.`
              : tr`AI chưa xem được. Chạm ảnh trong xấp để thử lại.`}
        </Text>
      </Animated.View>
    );
  const copy = resultCopy(shot.preview.result);
  const tone = TONE[copy.tone];
  return (
    <Animated.View key={shot.key} entering={rise(0)} style={card}>
      <View style={{ flexDirection: 'row', alignItems: 'center', gap: u(14) }}>
        <View style={{ flex: 1, gap: u(8) }}>
          <View
            style={{
              alignSelf: 'flex-start',
              paddingHorizontal: u(10),
              height: u(24),
              borderRadius: u(12),
              justifyContent: 'center',
              backgroundColor: tone,
            }}
          >
            <Text
              maxFontSizeMultiplier={MAX_SCALE}
              style={{ fontSize: u(12), fontWeight: '600', color: colors.forest }}
            >
              {copy.tag}
            </Text>
          </View>
          <Text
            accessibilityRole="header"
            maxFontSizeMultiplier={MAX_SCALE}
            style={[type(u, 22, 26, -0.02), { color: '#fff' }]}
          >
            {copy.title}
          </Text>
        </View>
        <ConfidenceRing value={shot.preview.result.confidence} color={tone} size={u(58)} />
      </View>
      <Text
        maxFontSizeMultiplier={MAX_SCALE}
        style={[type(u, 13, 18), { marginTop: u(10), color: 'rgba(255,255,255,0.85)' }]}
      >
        {copy.advice}
      </Text>
    </Animated.View>
  );
}
