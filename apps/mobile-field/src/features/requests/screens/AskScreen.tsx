import { useLingui } from '@lingui/react/macro';
import { router } from 'expo-router';
import { StatusBar } from 'expo-status-bar';
import { Lock, Package, ShieldAlert, Tag, Warehouse, Zap } from 'lucide-react-native';
import { useMemo, useReducer, useRef, useState } from 'react';
import { Platform, Switch, Text, TextInput, View } from 'react-native';
import { ApiError } from '@/api/errors';
import { outbox } from '@/sync';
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
import {
  checkRequest,
  initialRequestForm,
  moveTargets,
  requestFormReducer,
  requestUnit,
} from '../utils/requests';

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
  const { t, i18n } = useLingui();
  const en = i18n.locale === 'en';
  const { u } = useDesign();
  const barns = useTargetBarns();
  const ask = useAsk();
  const initial = initialRequestForm(type, initialSupplyName, initialSupplyMeasure);
  const [form, update] = useReducer(requestFormReducer, initial);
  const { toBarnId, moved, urgency, reason, supplyName, quantity } = form;
  const unit = requestUnit(form.unit, i18n.locale);
  const [picking, setPicking] = useState(false);
  const sending = useRef(false);
  const [error, setError] = useState<string | null>(null);

  const options = useMemo(
    () =>
      (type === 'ISOLATION'
        ? (barns.data ?? []).filter((b) => b.id !== fromBarnId && b.layout?.purpose === 'ISOLATION')
        : moveTargets(barns.data ?? [], fromBarnId)
      ).map((b) => {
        const room = b.capacity - b.occupancy;
        return {
          key: b.id,
          title: b.name,
          sub: en
            ? room > 0
              ? `${room} available`
              : 'Full'
            : room > 0
              ? `còn ${room} chỗ`
              : 'đầy',
          disabled: room <= 0,
        };
      }),
    [barns.data, fromBarnId, type, en],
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
    if (sending.current) return;
    const missing = checkRequest(body, i18n.locale);
    if (missing) return setError(missing);
    sending.current = true;
    setError(null);
    ask.mutate(body, {
      onSuccess: () => {
        // This tab stays mounted. A queued request is already owned by the outbox.
        update({ reset: initial });
        router.replace({ pathname: '/bell', params: { tab: 'requests' } });
      },
      onSettled: () => {
        sending.current = false;
      },
      onError: (e) =>
        setError(
          outbox.storageFailed
            ? t`Chưa lưu được trên máy. Giữ màn hình này, kiểm tra bộ nhớ rồi thử lại.`
            : e instanceof ApiError && e.status === 409
              ? en
                ? 'The records have changed. Refresh and try again.'
                : 'Bò đã ở chuồng này hoặc vừa có yêu cầu khác. Tải lại rồi thử.'
              : e instanceof ApiError && e.status === 400
                ? en
                  ? 'Check the request details and try again.'
                  : 'Thông tin chưa hợp lệ. Kiểm tra lại chuồng và lý do.'
                : en
                  ? 'Could not send the request. Check your connection and try again.'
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
        title={
          en
            ? {
                SUPPLY: 'Request supplies',
                CATTLE_MOVE: 'Request a barn transfer',
                ISOLATION: 'Request isolation',
              }[type]
            : TITLE[type]
        }
        subtitle={supply ? fromBarnName : [code, fromBarnName].filter(Boolean).join(' · ')}
        back
      />
      <KeyboardAwareScrollView contentContainerStyle={{ padding: u(20), gap: u(22) }}>
        {supply ? (
          <View>
            <GroupTitle>{en ? 'SUPPLIES' : 'VẬT TƯ'}</GroupTitle>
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
                {field(
                  supplyName,
                  (supplyName) => update({ supplyName }),
                  en ? 'Enter the item name' : 'Nhập tên vật tư',
                  {
                    accessibilityLabel: en ? 'Item name' : 'Tên vật tư',
                    maxLength: 120,
                  },
                )}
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
                  {en ? 'Qty' : 'SL'}
                </Text>
                {field(quantity, (quantity) => update({ quantity }), '0', {
                  accessibilityLabel: en ? 'Quantity' : 'Số lượng',
                  keyboardType: 'decimal-pad',
                  inputAccessoryViewID: Platform.OS === 'ios' ? KEYBOARD_DONE_ID : undefined,
                  maxLength: 9,
                })}
                <View style={{ width: u(104) }}>
                  {field(unit, (unit) => update({ unit }), en ? 'Unit' : 'Đơn vị', {
                    accessibilityLabel: en ? 'Unit' : 'Đơn vị',
                    maxLength: 20,
                    textAlign: 'right',
                  })}
                </View>
              </View>
            </Group>
          </View>
        ) : (
          <View style={{ gap: u(10) }}>
            <GroupTitle>
              {type === 'ISOLATION'
                ? en
                  ? 'ISOLATION BARN'
                  : 'SANG CHUỒNG CÁCH LY'
                : en
                  ? 'DESTINATION BARN'
                  : 'SANG CHUỒNG'}
            </GroupTitle>
            <Group>
              <GroupRow
                icon={Tag}
                tone="brand"
                title={code ?? ''}
                sub={
                  fromBarnName
                    ? en
                      ? `Currently in ${fromBarnName}`
                      : `đang ở ${fromBarnName}`
                    : null
                }
              />
              <GroupRow
                icon={type === 'ISOLATION' ? ShieldAlert : Warehouse}
                tone={type === 'ISOLATION' ? 'danger' : 'plain'}
                title={target?.title ?? (en ? 'Choose a barn' : 'Chọn chuồng')}
                sub={
                  target?.sub ??
                  (options.length === 0 && !barns.isLoading
                    ? en
                      ? 'No eligible barns'
                      : 'Không có chuồng phù hợp'
                    : null)
                }
                onPress={() => setPicking(true)}
              />
              <GroupRow
                icon={Zap}
                tone={moved ? 'warning' : 'plain'}
                title={en ? 'Already moved' : 'Đã dắt sang rồi'}
                sub={
                  moved
                    ? en
                      ? 'Urgent: use the current time as the transfer time'
                      : 'Gấp, ghi giờ dắt là bây giờ'
                    : null
                }
                subColor={colors.warning}
                chevron={false}
                right={
                  <Switch
                    value={moved}
                    onValueChange={(moved) => update({ moved })}
                    trackColor={{ true: colors.brand, false: colors.lineStrong }}
                    accessibilityLabel={en ? 'Already moved' : 'Đã dắt sang rồi'}
                  />
                }
              />
            </Group>
          </View>
        )}

        <View>
          <GroupTitle>{en ? 'URGENCY' : 'MỨC GẤP'}</GroupTitle>
          <Segmented
            label={en ? 'Urgency' : 'Mức gấp'}
            options={
              en
                ? URGENCY.map(({ key }) => ({
                    key,
                    label: { NORMAL: 'Normal', HIGH: 'High', URGENT: 'Urgent' }[key],
                  }))
                : URGENCY
            }
            value={urgency}
            onChange={(urgency) => update({ urgency })}
          />
        </View>

        <TextField
          label={en ? 'Reason' : 'Lý do'}
          value={reason}
          onChangeText={(reason) => update({ reason })}
          maxLength={500}
          multiline
          placeholder={t`Nhập ghi chú`}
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
        title={
          type === 'ISOLATION'
            ? en
              ? 'Isolation barn'
              : 'Chuồng cách ly'
            : en
              ? 'Destination barn'
              : 'Sang chuồng'
        }
        options={options}
        selected={toBarnId}
        onPick={(toBarnId) => update({ toBarnId })}
        onClose={() => setPicking(false)}
      />
    </KeyboardAwareView>
  );
}
