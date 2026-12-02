import { useLingui } from '@lingui/react/macro';
import { CameraView, useCameraPermissions, type BarcodeScanningResult } from 'expo-camera';
import { StatusBar } from 'expo-status-bar';
import { ChevronRight, X, Zap, ZapOff } from 'lucide-react-native';
import { useRef, useState } from 'react';
import {
  ActivityIndicator,
  Linking,
  Modal,
  Pressable,
  ScrollView,
  Text,
  TextInput,
  View,
} from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { KeyboardAwareView, PrimaryButton } from '@/components/ui';
import { MAX_SCALE, useDesign } from '@/theme/responsive';
import { findTags, matchTag, readTagCode, searchFarmTags } from '../utils/intakeRun';

/**
 * Quét thẻ tai: the camera reads the QR code or barcode printed on an ear tag. With the task's codes it opens that cow
 * (a tag not one of them is said so, and the scanner keeps looking); without them it reads the number off a tag a cow
 * arrived with (anything that is not a tag number is said so). A tag too dirty to read is typed instead: a few digits
 * ("123") list the task's tags ending with them, one tap opens that cow (shared by Kiểm tra đàn, Nhập bò, cân xuất bán).
 */
export function TagScanner({
  open,
  codes,
  fuzzy = false,
  loadingCodes = false,
  metaByCode,
  missLabel,
  onFound,
  onClose,
}: {
  open: boolean;
  /** The intake's or farm's codes to open one of; none: read any tag number. */
  codes?: string[];
  /** Enable broader near-match ranking (exact -> suffix -> prefix -> contains -> shorthand) for whole-farm lookup. */
  fuzzy?: boolean;
  /** True while farm codes are still being fetched, preventing premature fallback or "not found". */
  loadingCodes?: boolean;
  /** Optional subtitle per ear tag (e.g. barn name / breed) shown alongside matches. */
  metaByCode?: Record<string, string>;
  /** Custom message when a scanned barcode is not in `codes`. */
  missLabel?: (code: string) => string;
  onFound: (code: string) => void;
  onClose: () => void;
}) {
  const { t } = useLingui();
  const { u } = useDesign();
  const insets = useSafeAreaInsets();
  const [permission, requestPermission] = useCameraPermissions();
  const [torch, setTorch] = useState(false);
  const [miss, setMiss] = useState<string | null>(null);
  const [typed, setTyped] = useState('');
  // One read is acted on: the camera keeps reporting the same tag while it is in view.
  const seen = useRef<string | null>(null);
  // Typed: the task's/farm's tags it names, or (no codes) the tag number itself.
  const hits = codes ? (fuzzy ? searchFarmTags(typed, codes) : findTags(typed, codes)) : [];
  const own = codes || loadingCodes ? null : readTagCode(typed);
  const choose = (code: string) => {
    setTyped('');
    onFound(code);
    onClose();
  };

  const read = ({ data }: BarcodeScanningResult) => {
    if (!data || data === seen.current) return;
    seen.current = data;
    const code = codes ? matchTag(data, codes) : readTagCode(data);
    if (code) {
      setMiss(null);
      onFound(code);
      onClose();
    } else setMiss(data.trim());
  };

  const text = (size: number, weight: '600' | '700' | '800' = '600') => ({
    color: '#fff',
    fontSize: u(size),
    fontWeight: weight,
  });

  const canOpenSettings = permission?.status === 'denied' && permission?.canAskAgain === false;

  return (
    <Modal
      visible={open}
      animationType="slide"
      onRequestClose={onClose}
      onShow={() => {
        seen.current = null;
        setMiss(null);
        setTyped('');
        setTorch(false);
      }}
      presentationStyle="fullScreen"
      statusBarTranslucent
      navigationBarTranslucent
    >
      <KeyboardAwareView
        style={{ flex: 1, backgroundColor: '#000', justifyContent: 'flex-end' }}
      >
        <StatusBar style="light" />
        {open && permission?.granted ? (
          <CameraView
            style={{ position: 'absolute', inset: 0 }}
            enableTorch={torch}
            barcodeScannerSettings={{
              barcodeTypes: [
                'qr',
                'datamatrix',
                'code128',
                'code39',
                'code93',
                'ean13',
                'ean8',
                'itf14',
                'codabar',
              ],
            }}
            onBarcodeScanned={open ? read : undefined}
          />
        ) : (
          <View style={{ flex: 1, justifyContent: 'center', paddingHorizontal: u(28), gap: u(16) }}>
            <Text maxFontSizeMultiplier={MAX_SCALE} style={[text(17), { textAlign: 'center' }]}>
              {canOpenSettings
                ? t`Quyền camera đang tắt. Mở Cài đặt để bật camera, hoặc gõ mã thẻ tai bên dưới.`
                : t`Cần quyền camera để quét thẻ tai.`}
            </Text>
            <PrimaryButton
              label={canOpenSettings ? t`Mở Cài đặt` : t`Cho phép dùng camera`}
              onPress={() =>
                canOpenSettings ? void Linking.openSettings() : void requestPermission()
              }
            />
          </View>
        )}

        <View
          style={{
            position: 'absolute',
            top: Math.max(insets.top, 24) + u(8),
            left: u(16),
            right: u(16),
            flexDirection: 'row',
            alignItems: 'center',
            gap: u(10),
          }}
        >
          <Text maxFontSizeMultiplier={MAX_SCALE} style={[text(18, '800'), { flex: 1 }]}>
            {t`Quét thẻ tai`}
          </Text>
          {open && permission?.granted && (
            <Pressable
              accessibilityRole="button"
              accessibilityLabel={torch ? t`Tắt đèn pin` : t`Bật đèn pin`}
              onPress={() => setTorch((v) => !v)}
              hitSlop={8}
              style={{
                width: Math.max(44, u(40)),
                height: Math.max(44, u(40)),
                borderRadius: Math.max(22, u(20)),
                alignItems: 'center',
                justifyContent: 'center',
                backgroundColor: 'rgba(0,0,0,0.45)',
              }}
            >
              {torch ? (
                <Zap size={u(20)} color="#facc15" fill="#facc15" />
              ) : (
                <ZapOff size={u(20)} color="#fff" />
              )}
            </Pressable>
          )}
          <Pressable
            accessibilityRole="button"
            accessibilityLabel={t`Đóng camera`}
            onPress={onClose}
            hitSlop={10}
            style={{
              width: Math.max(44, u(40)),
              height: Math.max(44, u(40)),
              borderRadius: Math.max(22, u(20)),
              alignItems: 'center',
              justifyContent: 'center',
              backgroundColor: 'rgba(0,0,0,0.45)',
            }}
          >
            <X size={u(22)} color="#fff" />
          </Pressable>
        </View>

        {/* The tag's code goes inside the frame. */}
        <View
          pointerEvents="none"
          style={{
            position: 'absolute',
            left: u(48),
            right: u(48),
            top: '34%',
            height: u(150),
            borderRadius: u(18),
            borderWidth: 2,
            borderColor: miss ? '#fda4af' : 'rgba(255,255,255,0.9)',
          }}
        />

        <View
          style={{
            paddingTop: u(16),
            paddingBottom: insets.bottom + u(20),
            paddingHorizontal: u(20),
            gap: u(10),
            backgroundColor: 'rgba(0,0,0,0.55)',
          }}
        >
          <View style={{ alignItems: 'center', gap: u(4) }}>
            <Text
              maxFontSizeMultiplier={MAX_SCALE}
              style={[text(15, '700'), { textAlign: 'center' }]}
            >
              {miss
                ? missLabel
                  ? missLabel(miss)
                  : t`Thẻ ${miss} không có trong phiếu này`
                : t`Đưa mã trên thẻ tai vào khung`}
            </Text>
            <Text
              maxFontSizeMultiplier={MAX_SCALE}
              style={[text(13), { opacity: 0.8, textAlign: 'center' }]}
            >
              {t`Đọc mã QR hoặc mã vạch in trên thẻ`}
            </Text>
          </View>

          {/* A tag too dirty to read: type its number. */}
          <TextInput
            value={typed}
            onChangeText={setTyped}
            placeholder={codes ? t`Nhập số thẻ` : t`Nhập mã thẻ`}
            placeholderTextColor="rgba(255,255,255,0.6)"
            autoCapitalize="characters"
            autoCorrect={false}
            returnKeyType="go"
            accessibilityLabel={t`Gõ số thẻ tai`}
            maxFontSizeMultiplier={MAX_SCALE}
            onSubmitEditing={() => {
              if (hits.length === 1) choose(hits[0]);
              else if (own) choose(own);
            }}
            style={{
              height: u(48),
              borderRadius: u(12),
              paddingHorizontal: u(14),
              backgroundColor: 'rgba(255,255,255,0.16)',
              color: '#fff',
              fontSize: u(17),
            }}
          />
          {typed.trim() !== '' ? (
            loadingCodes && (!codes || codes.length === 0) ? (
              <View
                style={{
                  flexDirection: 'row',
                  alignItems: 'center',
                  justifyContent: 'center',
                  gap: u(8),
                  minHeight: u(46),
                  borderRadius: u(12),
                  paddingHorizontal: u(14),
                  backgroundColor: '#fff',
                }}
              >
                <ActivityIndicator size="small" color="#111827" />
                <Text
                  maxFontSizeMultiplier={MAX_SCALE}
                  style={{ fontSize: u(15), fontWeight: '600', color: '#4b5563' }}
                >
                  Đang tải danh sách mã thẻ…
                </Text>
              </View>
            ) : hits.length > 0 || own ? (
              <ScrollView
                keyboardShouldPersistTaps="handled"
                bounces={false}
                style={{
                  maxHeight: u(220),
                  flexGrow: 0,
                  borderRadius: u(12),
                  backgroundColor: '#fff',
                }}
              >
                {(own ? [own] : hits).map((code, i) => {
                  const meta = !own ? metaByCode?.[code] : undefined;
                  return (
                    <Pressable
                      key={code}
                      accessibilityRole="button"
                      accessibilityLabel={own ? t`Dùng mã ${code}` : t`Mở bò ${code}`}
                      onPress={() => choose(code)}
                      cssInterop={false}
                      style={({ pressed }) => ({
                        width: '100%',
                        flexDirection: 'row',
                        alignItems: 'center',
                        gap: u(10),
                        minHeight: u(48),
                        paddingHorizontal: u(14),
                        paddingVertical: u(10),
                        borderTopWidth: i === 0 ? 0 : 1,
                        borderTopColor: '#e5e7eb',
                        backgroundColor: pressed ? '#f3f4f6' : '#fff',
                      })}
                    >
                      <View style={{ flex: 1, minWidth: 0 }}>
                        <Text
                          numberOfLines={1}
                          maxFontSizeMultiplier={MAX_SCALE}
                          style={{ fontSize: u(17), fontWeight: '700', color: '#111827' }}
                        >
                          {own ? t`Dùng mã ${code}` : code}
                        </Text>
                        {meta ? (
                          <Text
                            numberOfLines={1}
                            maxFontSizeMultiplier={MAX_SCALE}
                            style={{ fontSize: u(13), fontWeight: '500', color: '#6b7280', marginTop: 2 }}
                          >
                            {meta}
                          </Text>
                        ) : null}
                      </View>
                      <ChevronRight size={u(18)} color="#9ca3af" />
                    </Pressable>
                  );
                })}
              </ScrollView>
            ) : (
              <Text
                maxFontSizeMultiplier={MAX_SCALE}
                style={[text(13), { color: '#fda4af', textAlign: 'center' }]}
              >
                {codes
                  ? t`Không có thẻ nào khớp ${typed.trim()}`
                  : t`Mã thẻ chỉ gồm chữ, số và dấu -`}
              </Text>
            )
          ) : null}
        </View>
      </KeyboardAwareView>
    </Modal>
  );
}
