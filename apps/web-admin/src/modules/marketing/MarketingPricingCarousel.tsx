import { useLingui } from '@lingui/react/macro';
import { useQuery } from '@tanstack/react-query';
import React, { useState } from 'react';
import { ArrowRight, Check } from 'lucide-react';
import { Link } from 'react-router-dom';
import cowHead from '@/assets/linocut-cow-head.svg';
import { appLink, appOrigin } from '@/config/hosts';
import { BillingPeriodToggle } from '@/components/domain/BillingPeriodToggle';
import { isFixedPlan, periodPriceOf } from '@/modules/tenant/account/accountModel';
import { PriceShelf } from '@/components/domain/PriceShelf';
import type { CardAction, PriceItem } from '@/components/domain/PriceCard';
import { listServicePlans } from '@/api/tenant/subscription';
import { formatVnd } from '@/utils/format';
import { formulaQuote, limitLines } from '@/modules/tenant/account/components/planItems';

type LandingPlan = PriceItem & {
  features: string[];
  actionLabel: string;
  href: string;
  priceLabel?: string;
  /** The price is the lowest one: the plan is priced by herd size. */
  from?: boolean;
};

const COW_MASK: React.CSSProperties = {
  WebkitMask: `url(${cowHead}) center/100% 100% no-repeat`,
  mask: `url(${cowHead}) center/100% 100% no-repeat`,
};

export const MarketingPricingCarousel: React.FC<{ isDark: boolean }> = ({ isDark }) => {
  const { t } = useLingui();
  const catalog = useQuery({ queryKey: ['public', 'service-plans'], queryFn: listServicePlans });
  const [picked, setPicked] = useState<string | null>(null);
  const [months, setMonths] = useState<1 | 12>(1);
  const fixed = catalog.data?.some(isFixedPlan);
  const plans: LandingPlan[] = (catalog.data ?? [])
    .filter((plan) => plan.defaultPlan || plan.purchasable)
    .sort((a, b) => Number(b.defaultPlan) - Number(a.defaultPlan) || a.price - b.price)
    .flatMap<LandingPlan>((plan) => {
      if (isFixedPlan(plan)) {
        const offer = periodPriceOf(plan, months);
        const policy = plan.fixedPolicy;
        if (!policy || (!plan.defaultPlan && !offer)) return [];
        const winHours = policy.aiWindowHours;
        return [
          {
            id: plan.id,
            name: plan.name,
            sub: plan.defaultPlan
              ? t`Gói mặc định khi tạo tài khoản`
              : t`Giá cố định · dùng chung mọi trại`,
            price: offer?.priceVnd ?? 0,
            billingPeriodMonths: months,
            limits: null,
            priceLabel: plan.defaultPlan ? t`Miễn phí` : undefined,
            features: [
              ...(policy.scanOn
                ? [
                    `${t`Quét da AI / ${winHours} giờ`} · ${policy.aiVisionWindowLimit.toLocaleString('vi-VN')}`,
                  ]
                : []),
              ...(policy.botOn
                ? [
                    `${t`Trợ lý AI / ${winHours} giờ`} · ${policy.aiAgentWindowLimit.toLocaleString('vi-VN')}`,
                  ]
                : []),
              ...(policy.fcrReport ? [t`Báo cáo FCR`] : []),
              ...(policy.lotProfit ? [t`Lãi lỗ theo lô`] : []),
              ...(policy.prioritySupport ? [t`Hỗ trợ ưu tiên`] : []),
            ],
            actionLabel: plan.defaultPlan ? t`Bắt đầu miễn phí` : t`Đăng ký`,
            href: '/register',
          },
        ];
      }
      const quote = formulaQuote(plan);
      if (!quote) return [];
      const { cows } = quote;
      const perCow = formatVnd(plan.formula!.perCowVnd);
      const paid = plan.price > 0;
      return [
        {
          id: plan.id,
          name: plan.name,
          sub: plan.defaultPlan ? t`Gói mặc định khi tạo trại` : t`Theo số bò, thanh toán theo năm`,
          price: plan.price,
          billingPeriodMonths: 12,
          limits: null,
          priceLabel: paid ? undefined : t`Miễn phí`,
          from: paid,
          features: [
            paid ? t`${cows} con bò, thêm ${perCow} mỗi con` : t`Miễn phí đến ${cows} con bò`,
            ...limitLines(quote),
          ],
          actionLabel: paid ? t`Đăng ký` : t`Bắt đầu miễn phí`,
          href: '/register',
        },
      ];
    });
  const selectedId =
    plans.find((p) => p.id === picked)?.id ??
    plans.find((p) => p.price > 0)?.id ??
    plans[0]?.id ??
    '';

  if (!plans.length) {
    return (
      <p
        className={`m-0 py-16 text-center text-sm ${isDark ? 'text-neutral-400' : 'text-neutral-500'}`}
      >
        {catalog.isLoading
          ? t`Đang tải các gói…`
          : catalog.error
            ? t`Chưa tải được bảng giá. Thử lại sau.`
            : t`Chưa có gói nào đang bán.`}
      </p>
    );
  }

  const periodOf = (plan: LandingPlan) => {
    const months = plan.billingPeriodMonths ?? 1;
    return months === 1 ? t`/tháng` : months === 12 ? t`/năm` : t`/${months} tháng`;
  };
  const actionOf = (plan: LandingPlan): CardAction => ({ label: plan.actionLabel });
  const priceLabelOf = (plan: LandingPlan) =>
    plan.priceLabel ?? `${plan.price.toLocaleString('vi-VN')} ₫`;

  return (
    <div className={`flex h-[740px] w-full flex-col ${isDark ? 'dark' : ''}`}>
      {fixed && (
        <div className="flex justify-center">
          <BillingPeriodToggle months={months} onChange={setMonths} />
        </div>
      )}
      <PriceShelf<LandingPlan>
        items={plans}
        selectedId={selectedId}
        onPick={(plan) => setPicked(plan.id)}
        actionOf={actionOf}
        priceLabelOf={priceLabelOf}
        surfaceClassName="bg-transparent"
        floor={false}
        intro
        label={t`Các gói dịch vụ`}
        cardHeight={500}
        renderCard={(plan, hot, action) => {
          const ctaClass = `flex h-11 w-full shrink-0 items-center justify-center gap-1.5 rounded-full text-[13px] font-bold transition-transform focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-focus ${
            hot
              ? isDark
                ? 'bg-brand text-black shadow-[0_12px_22px_-12px_rgba(0,0,0,.5)]'
                : 'bg-ink text-surface shadow-[0_12px_22px_-12px_rgba(0,0,0,.5)]'
              : 'bg-transparent text-ink shadow-[inset_0_0_0_1px_var(--color-line-strong)]'
          }`;

          return (
            <article
              className={`relative flex h-full w-full flex-col overflow-hidden rounded-3xl bg-surface text-left text-ink tabular-nums ${
                hot
                  ? 'shadow-[0_0_0_1.5px_var(--color-brand),0_30px_56px_-28px_rgba(0,90,60,.45),0_2px_6px_rgba(15,23,42,.06)]'
                  : 'shadow-[0_0_0_1px_var(--color-line),0_14px_30px_-24px_rgba(15,23,42,.35)]'
              }`}
            >
              <div aria-hidden className="relative h-[132px] shrink-0">
                <span
                  className={`absolute left-1/2 top-4 h-32 w-[220px] -translate-x-1/2 rounded-[50%] bg-[radial-gradient(closest-side,rgba(0,135,90,.13),rgba(0,135,90,0))] transition-opacity duration-500 ${hot ? 'opacity-100' : 'opacity-0'}`}
                />
                <span
                  className={`absolute left-1/2 top-3 h-[124px] w-[136px] -translate-x-1/2 bg-brand-ink transition-opacity duration-500 ${hot ? 'opacity-100' : 'opacity-40'}`}
                  style={COW_MASK}
                />
                <span className="absolute inset-x-0 bottom-0 h-7 bg-[linear-gradient(180deg,transparent,var(--color-surface)_90%)]" />
                {plan.chip && (
                  <span className="absolute left-6 top-5 flex h-6 items-center rounded-full bg-brand px-2.5 text-[10px] font-bold uppercase tracking-[.08em] text-white dark:text-black">
                    {plan.chip}
                  </span>
                )}
              </div>

              <div className="flex min-h-0 flex-1 flex-col px-6 pb-6">
                <h3 className="m-0 h-6 truncate text-center text-xl font-extrabold leading-6 tracking-[-0.02em]">
                  {plan.name}
                </h3>
                <span className="mt-1 h-4 truncate text-center text-[12px] leading-4 text-ink-muted">
                  {plan.sub}
                </span>

                <div className="mt-4 flex h-10 items-baseline justify-center gap-1 whitespace-nowrap">
                  {plan.price > 0 ? (
                    <>
                      {plan.from && (
                        <span className="mr-1 text-[12.5px] text-ink-muted">{t`Từ`}</span>
                      )}
                      <b
                        className={`text-[30px] font-extrabold leading-10 tracking-[-0.03em] ${hot ? 'text-brand-ink' : ''}`}
                      >
                        {plan.price.toLocaleString('vi-VN')}
                      </b>
                      <span className={`text-base font-bold ${hot ? 'text-brand-ink' : ''}`}>
                        ₫
                      </span>
                      <span className="ml-1 text-[12.5px] text-ink-muted">{periodOf(plan)}</span>
                    </>
                  ) : (
                    <b className="text-[30px] font-extrabold leading-10 tracking-[-0.03em]">
                      {plan.priceLabel}
                    </b>
                  )}
                </div>

                <ul className="m-0 mt-4 min-h-0 flex-1 list-none space-y-2 p-0">
                  {plan.features.map((feature) => (
                    <li
                      key={feature}
                      className="flex items-start gap-2 text-[12px] leading-4 text-ink-muted"
                    >
                      <Check className="mt-0.5 h-3.5 w-3.5 shrink-0 text-brand" aria-hidden />
                      <span>{feature}</span>
                    </li>
                  ))}
                </ul>

                {/* Every card's button signs up; on a side card it does not first bring the card to the centre. */}
                {appOrigin() ? (
                  <a
                    href={appLink(plan.href)}
                    onClick={(event) => event.stopPropagation()}
                    className={`${ctaClass} cursor-pointer no-underline hover:scale-[1.01] active:scale-[0.98]`}
                  >
                    {action.label}
                    {hot && <ArrowRight className="h-4 w-4" aria-hidden />}
                  </a>
                ) : (
                  <Link
                    to={plan.href}
                    onClick={(event) => event.stopPropagation()}
                    className={`${ctaClass} cursor-pointer no-underline hover:scale-[1.01] active:scale-[0.98]`}
                  >
                    {action.label}
                    {hot && <ArrowRight className="h-4 w-4" aria-hidden />}
                  </Link>
                )}
              </div>
            </article>
          );
        }}
      />
    </div>
  );
};
