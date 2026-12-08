import { useLingui } from '@lingui/react/macro';
import { router } from 'expo-router';
import { StatusBar } from 'expo-status-bar';
import { Lock, Package, ShieldAlert, Tag, Warehouse, Zap } from 'lucide-react-native';
import { useMemo, useState } from 'react';
import {
  Platform,
  Switch,
  Text,
  TextInput,
  View,
} from 'react-native';
import { ApiError } from '@/api/errors';
import type { RequestType, Urgency } from '@/api/requests.api';
import {
  FooterBar,
  Group,
  GroupRow,
  GroupTitle,
  IconTile,
  KEYBOARD_DONE_ID,
  KeyboardAwareScrollView,
  KeyboardAwareView,
  PickerSheet,
  ScreenHeader,
  Segmented,
  TextField,
} from '@/components/ui';
import type { SupplyMeasure } from '@/lib/supplyMeasure';
import { colors } from '@/theme/colors';
import { MAX_SCALE, useDesign } from '@/theme/responsive';
import { useAsk, useTargetBarns } from '../hooks/useRequests';
import { checkRequest } from '../utils/requests';

const TITLE: Record<RequestType, string> = {
  CATTLE_MOVE: 'Xin chuyển chuồng',
  ISOLATION: 'Xin cách ly',
  SUPPLY: 'Xin vật tư',
};

const URGENCY: { key: Urgency; label: string }[] = [
  { key: 'NORMAL', label: 'Bình thường' },
  { key: 'HIGH', label: 'Gấp' },
  { key: 'URGENT', label: 'Rất gấp' },
];

const pad = (n: number) => String(n).padStart(2, '0');
const localNow = () => {
  const d = new Date();
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}:00`;
};

/**
 * Xin làm (canvas AskFirst): work the owner must allow first. A move or an isolation names the cow and the barn; a
 * supply names the item. The owner approves on the web and a task comes back to the bell.
 */
export function AskScreen({
  type,
  cattleId,
  code,
  fromBarnId,
  fromBarnName,
  initialSupplyName,
  initialSupplyMeasure,
}: {
  type: RequestType;
  cattleId?: string;
  code?: string;
  fromBarnId?: string;
  fromBarnName?: string;
  initialSupplyName?: string;
  initialSupplyMeasure?: SupplyMeasure;
}) {
  const { t } = useLingui();
  const { u } = useDesign();
  const barns = useTargetBarns();
  const ask = useAsk();
  const [toBarnId, setToBarnId] = useState<string | null>(null);
  const [picking, setPicking] = useState(false);
  const [moved, setMoved] = useState(false);
  const [urgency, setUrgency] = useState<Urgency>(type === 'ISOLATION' ? 'HIGH' : 'NORMAL');
  const [reason, setReason] = useState('');
  const [supplyName, setSupplyName] = useState(initialSupplyName ?? '');
  const [quantity, setQuantity] = useState(initialSupplyMeasure?.quantity ?? '');
  const [unit, setUnit] = useState(initialSupplyMeasure?.unit ?? (initialSupplyName ? '' : 'bao'));
  const [error, setError] = useState<string | null>(null);

  const options = useMemo(
    () =>
      (barns.data ?? [])
        .filter((b) => b.id !== fromBarnId)
        .filter((b) =>
          type === 'ISOLATION'
            ? b.layout?.purpose === 'ISOLATION'
            : b.layout?.purpose !== 'ISOLATION',
        )
        .map((b) => {
          const room = b.capacity - b.occupancy;
          return {
            key: b.id,
            title: b.name,
            sub: room > 0 ? `còn ${room} chỗ` : 'đầy',
            disabled: room <= 0,
          };
        }),
    [barns.data, fromBarnId, type],
  );
  const target = options.find((o) => o.key === toBarnId);
  const supply = type === 'SUPPLY';

  const body = {
    type,
    urgency,
    reason: reason.trim(),
    ...(supply
      ? {
          supplyName: supplyName.trim(),
          supplyQuantity: Number(quantity.replace(',', '.')) || undefined,
          supplyUnit: unit.trim(),
        }
      : {
          cattleIds: cattleId ? [cattleId] : [],
          toBarnId: toBarnId ?? undefined,
          alreadyMovedAt: moved ? localNow() : undefined,
        }),
  };

  const send = () => {
    const missing = checkRequest(body);
    if (missing) return setError(missing);
    setError(null);
    ask.mutate(body, {
      onSuccess: () => router.replace({ pathname: '/bell', params: { tab: 'requests' } }),
      onError: (e) =>
        setError(
          e instanceof ApiError && e.status === 409
            ? 'Bò đã ở chuồng này hoặc vừa có yêu cầu khác. Tải lại rồi thử.'
            : e instanceof ApiError && e.status === 400
              ? 'Thông tin chưa hợp lệ. Kiểm tra lại chuồng và lý do.'
              : 'Chưa gửi được. Kiểm tra mạng rồi thử lại.',
        ),
    });
  };

  const field = (value: string, onChange: (v: string) => void, placeholder: string, extra = {}) => (
    <TextInput
      value={value}
      onChangeText={onChange}
      placeholder={placeholder}
      placeholderTextColor={colors.inkMuted}
      maxFontSizeMultiplier={MAX_SCALE}
      style={{
        flex: 1,
        fontSize: u(17),
        fontWeight: '400',
        color: colors.ink,
        paddingVertical: u(14),
      }}
      {...extra}
    />
  );

  return (
    <KeyboardAwareView style={{ flex: 1, backgroundColor: colors.ground }}>
      <StatusBar style="dark" />
      <ScreenHeader
        compact
        title={TITLE[type]}
        subtitle={supply ? fromBarnName : [code, fromBarnName].filter(Boolean).join(' · ')}
        back
      />
      <KeyboardAwareScrollView contentContainerStyle={{ padding: u(20), gap: u(22) }}>
        {supply ? (
          <View>
            <GroupTitle>VẬT TƯ</GroupTitle>
            <Group>
              <View
                style={{
                  flexDirection: 'row',
                  alignItems: 'center',
                  gap: u(12),
                  paddingHorizontal: u(14),
                }}
              >
                <IconTile icon={Package} />
                {field(supplyName, setSupplyName, 'Nhập tên vật tư', {
                  accessibilityLabel: 'Tên vật tư',
                  maxLength: 120,
                })}
              </View>
              <View
                style={{
                  flexDirection: 'row',
                  alignItems: 'center',
                  gap: u(12),
                  paddingHorizontal: u(14),
                }}
              >
                <Text
                  maxFontSizeMultiplier={MAX_SCALE}
                  style={{ width: u(32), fontSize: u(15), color: colors.inkMuted }}
                >
                  SL
                </Text>
                {field(quantity, setQuantity, '0', {
                  accessibilityLabel: 'Số lượng',
                  keyboardType: 'decimal-pad',
                  inputAccessoryViewID: Platform.OS === 'ios' ? KEYBOARD_DONE_ID : undefined,
                  maxLength: 9,
                })}
                <View style={{ width: u(104) }}>
                  {field(unit, setUnit, 'Đơn vị', {
                    accessibilityLabel: 'Đơn vị',
                    maxLength: 20,
                    textAlign: 'right',
                  })}
                </View>
              </View>
            </Group>
          </View>
        ) : (
          <View style={{ gap: u(10) }}>
            <GroupTitle>{type === 'ISOLATION' ? 'SANG CHUỒNG CÁCH LY' : 'SANG CHUỒNG'}</GroupTitle>
            <Group>
              <GroupRow
                icon={Tag}
                tone="brand"
                title={code ?? ''}
                sub={fromBarnName ? `đang ở ${fromBarnName}` : null}
              />
              <GroupRow
                icon={type === 'ISOLATION' ? ShieldAlert : Warehouse}
                tone={type === 'ISOLATION' ? 'danger' : 'plain'}
                title={target?.title ?? 'Chọn chuồng'}
                sub={
                  target?.sub ??
                  (options.length === 0 && !barns.isLoading ? 'Không có chuồng phù hợp' : null)
                }
                onPress={() => setPicking(true)}
              />
              <GroupRow
                icon={Zap}
                tone={moved ? 'warning' : 'plain'}
                title="Đã dắt sang rồi"
                sub={moved ? 'Gấp, ghi giờ dắt là bây giờ' : null}
                subColor={colors.warning}
                chevron={false}
                right={
                  <Switch
                    value={moved}
                    onValueChange={setMoved}
                    trackColor={{ true: colors.brand, false: colors.lineStrong }}
                    accessibilityLabel="Đã dắt sang rồi"
                  />
                }
              />
            </Group>
          </View>
        )}

        <View>
          <GroupTitle>MỨC GẤP</GroupTitle>
          <Segmented label="Mức gấp" options={URGENCY} value={urgency} onChange={setUrgency} />
        </View>

        <TextField
          label="Lý do"
          value={reason}
          onChangeText={setReason}
          maxLength={500}
          multiline
          placeholder="Nhập ghi chú"
        />
      </KeyboardAwareScrollView>

      <FooterBar
        safeBottom
        label={t`Gửi yêu cầu`}
        icon={Lock}
        tone={supply ? 'brand' : 'ink'}
        onPress={send}
        loading={ask.isPending}
        note={error}
      />

      <PickerSheet
        open={picking}
        title={type === 'ISOLATION' ? 'Chuồng cách ly' : 'Sang chuồng'}
        options={options}
        selected={toBarnId}
        onPick={setToBarnId}
        onClose={() => setPicking(false)}
      />
    </KeyboardAwareView>
  );
}
