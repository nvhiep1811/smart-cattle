import { useLingui } from '@lingui/react/macro';
import { useQuery } from '@tanstack/react-query';
import { Check, CircleCheck, PenLine, Timer, X } from 'lucide-react-native';
import { useEffect, useState } from 'react';
import { ActivityIndicator, Pressable, Text, View } from 'react-native';
import { ApiError } from '@/api/client';
import type { Proposal } from '@/api/agent.api';
import { getCattleTwin } from '@/api/cattle.api';
import { listBarns } from '@/api/farm.api';
import { herdKeys } from '@/features/cattle';
import { useProfile } from '@/hooks/useAuth';
import { colors } from '@/theme/colors';
import { iosText, MAX_SCALE, useDesign } from '@/theme/responsive';
import {
  countdown,
  proposalFields,
  proposalState,
  whenText,
  type ProposalField,
} from '../utils/agentView';
import { FIELD_LABEL, TOOL_TITLE } from './labels';

/** Ticks once a second while the proposal still waits for the worker. */
function useNow(running: boolean) {
  const [now, setNow] = useState(Date.now);
  useEffect(() => {
    if (!running) return;
    const timer = setInterval(() => setNow(Date.now()), 1000);
    return () => clearInterval(timer);
  }, [running]);
  return now;
}

/** The cow's ear tag: given by the proposal, else read from the herd (shared cache with the cow sheet). */
function CowTag({ id, code }: { id: string | null; code: string | null }) {
  const { t } = useLingui();
  const { farmId } = useProfile();
  const twin = useQuery({
    queryKey: herdKeys.twin(farmId, id ?? ''),
    queryFn: () => getCattleTwin(farmId, id!),
    enabled: !code && !!id,
    staleTime: 5 * 60_000,
  });
  return <>{code ?? twin.data?.code ?? t`Bò trong trại`}</>;
}

function BarnName({ id }: { id: string }) {
  const { t } = useLingui();
  const { farmId } = useProfile();
  const barns = useQuery({
    queryKey: herdKeys.barns(farmId),
    queryFn: () => listBarns(farmId),
    staleTime: 5 * 60_000,
  });
  return <>{barns.data?.find((b) => b.id === id)?.name ?? t`Chuồng trong trại`}</>;
}

function FieldValue({ f }: { f: ProposalField }) {
  const { t } = useLingui();
  switch (f.field) {
    case 'cow':
      return <CowTag id={f.id} code={f.code} />;
    case 'barn':
      return <BarnName id={f.id} />;
    case 'lot':
      return <>{t`Lô trong trại`}</>;
    case 'feed':
      return <>{t`Thức ăn trong kho`}</>;
    case 'fed':
    case 'weight':
      return <>{`${f.kg} kg`}</>;
    case 'when':
      return <>{whenText(f.at)}</>;
    default:
      return <>{f.text}</>;
  }
}

/**
 * A record the assistant drafted from what the worker said ("Ghi cân bò · SC-27001"): the green head with the time
 * left to decide, each field to check, then Bỏ or Xác nhận ghi (confirm, then write — one tap). Nothing is written
 * before that tap, and never on its own.
 */
export function ProposalCard({
  proposal,
  busy,
  error,
  onDecide,
}: {
  proposal: Proposal;
  busy: boolean;
  error: unknown;
  onDecide: (accept: boolean, confirmed: boolean) => void;
}) {
  const { t, i18n } = useLingui();
  const { u } = useDesign();
  const running =
    proposal.executionStatus === 'NOT_EXECUTED' &&
    (proposal.confirmationStatus === 'PENDING' ||
      proposal.confirmationStatus === 'CONFIRMED_PENDING_EXECUTION');
  const now = useNow(running);
  const state = proposalState(proposal, now);
  const open = state === 'pending' || state === 'confirmed';
  const left = open ? countdown(proposal.expiresAt, now) : null;
  const fields = proposalFields(proposal);
  const title = TOOL_TITLE[proposal.toolName];
  const headline = title ? i18n._(title) : t`Bản ghi`;
  const sub =
    state === 'done'
      ? t`Đã ghi vào sổ`
      : state === 'rejected'
        ? t`Đã bỏ, không ghi gì`
        : state === 'expired'
          ? t`Hết hạn, không ghi gì`
          : state === 'confirmed'
            ? t`Đã xác nhận, chưa ghi`
            : t`Chưa ghi gì`;
  const failure =
    error instanceof ApiError
      ? error.status === 409
        ? t`Bản ghi đã hết hạn hoặc dữ liệu vừa đổi. Nhờ trợ lý soạn lại.`
        : error.status === 403
          ? t`Bạn không có quyền ghi việc này.`
          : error.status === 0
            ? t`Cần có mạng để ghi.`
            : t`Chưa ghi được. Thử lại sau ít phút.`
      : error
        ? t`Chưa ghi được. Thử lại sau ít phút.`
        : null;
  const headColor = open || state === 'done' ? colors.brand : colors.inkMuted;

  return (
    <View
      accessibilityLabel={`${headline} · ${sub}`}
      style={{
        borderRadius: u(14),
        overflow: 'hidden',
        backgroundColor: colors.surface,
        borderWidth: 1,
        borderColor: colors.line,
      }}
    >
      <View
        style={{
          flexDirection: 'row',
          alignItems: 'center',
          gap: u(10),
          paddingHorizontal: u(14),
          paddingVertical: u(12),
          backgroundColor: headColor,
        }}
      >
        <View
          style={{
            width: u(34),
            height: u(34),
            borderRadius: u(9),
            backgroundColor: 'rgba(255,255,255,0.18)',
            alignItems: 'center',
            justifyContent: 'center',
          }}
        >
          {state === 'done' ? (
            <CircleCheck size={u(18)} color="#ffffff" />
          ) : (
            <PenLine size={u(18)} color="#ffffff" />
          )}
        </View>
        <View style={{ flex: 1, minWidth: 0 }}>
          <Text
            numberOfLines={1}
            maxFontSizeMultiplier={MAX_SCALE}
            style={[iosText(u, 'headline'), { color: '#ffffff' }]}
          >
            {headline}
          </Text>
          <Text
            numberOfLines={1}
            maxFontSizeMultiplier={MAX_SCALE}
            style={[iosText(u, 'footnote'), { color: 'rgba(255,255,255,0.82)' }]}
          >
            {sub}
          </Text>
        </View>
        {left && (
          <View
            accessibilityLabel={t`Còn ${left} để quyết định`}
            style={{
              flexDirection: 'row',
              alignItems: 'center',
              gap: u(4),
              paddingHorizontal: u(8),
              height: u(28),
              borderRadius: u(8),
              backgroundColor: 'rgba(255,255,255,0.18)',
            }}
          >
            <Timer size={u(14)} color="#ffffff" />
            <Text
              maxFontSizeMultiplier={MAX_SCALE}
              style={[
                iosText(u, 'footnote', '600'),
                { color: '#ffffff', fontVariant: ['tabular-nums'] },
              ]}
            >
              {left}
            </Text>
          </View>
        )}
      </View>

      {fields.map((f, i) => (
        <View
          key={`${f.field}-${i}`}
          style={{
            flexDirection: 'row',
            gap: u(12),
            paddingHorizontal: u(14),
            paddingVertical: u(10),
            borderTopWidth: i === 0 ? 0 : 1,
            borderTopColor: colors.line,
          }}
        >
          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            style={[iosText(u, 'subheadline'), { color: colors.inkMuted, width: u(96) }]}
          >
            {i18n._(FIELD_LABEL[f.field])}
          </Text>
          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            style={[iosText(u, 'subheadline', '600'), { color: colors.ink, flex: 1 }]}
          >
            <FieldValue f={f} />
          </Text>
        </View>
      ))}

      <View
        style={{
          borderTopWidth: 1,
          borderTopColor: colors.line,
          paddingHorizontal: u(14),
          paddingVertical: u(10),
          gap: u(8),
        }}
      >
        {open ? (
          <View style={{ flexDirection: 'row', justifyContent: 'flex-end', gap: u(8) }}>
            {state === 'pending' && (
              <Pressable
                accessibilityRole="button"
                disabled={busy}
                onPress={() => onDecide(false, false)}
                style={{
                  height: u(40),
                  paddingHorizontal: u(14),
                  borderRadius: u(10),
                  justifyContent: 'center',
                  opacity: busy ? 0.5 : 1,
                }}
              >
                <Text
                  maxFontSizeMultiplier={MAX_SCALE}
                  style={[iosText(u, 'subheadline', '600'), { color: colors.inkMuted }]}
                >
                  {t`Bỏ`}
                </Text>
              </Pressable>
            )}
            <Pressable
              accessibilityRole="button"
              disabled={busy}
              onPress={() => onDecide(true, state === 'confirmed')}
              style={{
                height: u(40),
                paddingHorizontal: u(16),
                borderRadius: u(10),
                backgroundColor: colors.brand,
                flexDirection: 'row',
                alignItems: 'center',
                gap: u(6),
                opacity: busy ? 0.7 : 1,
              }}
            >
              {busy ? (
                <ActivityIndicator size="small" color="#ffffff" />
              ) : (
                <Check size={u(16)} color="#ffffff" strokeWidth={2.6} />
              )}
              <Text
                maxFontSizeMultiplier={MAX_SCALE}
                style={[iosText(u, 'subheadline', '600'), { color: '#ffffff' }]}
              >
                {state === 'confirmed' ? t`Ghi lại` : t`Xác nhận ghi`}
              </Text>
            </Pressable>
          </View>
        ) : (
          <View style={{ flexDirection: 'row', alignItems: 'center', gap: u(6) }}>
            {state === 'done' ? (
              <Check size={u(16)} color={colors.brand} strokeWidth={2.6} />
            ) : (
              <X size={u(16)} color={colors.inkMuted} />
            )}
            <Text
              maxFontSizeMultiplier={MAX_SCALE}
              style={[
                iosText(u, 'footnote', '600'),
                { color: state === 'done' ? colors.brandInk : colors.inkMuted },
              ]}
            >
              {state === 'done' ? t`Đã ghi` : t`Không ghi gì`}
            </Text>
          </View>
        )}
        {failure && (
          <Text
            accessibilityRole="alert"
            maxFontSizeMultiplier={MAX_SCALE}
            style={[iosText(u, 'footnote', '600'), { color: colors.danger }]}
          >
            {failure}
          </Text>
        )}
      </View>
    </View>
  );
}
