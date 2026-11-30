import { useLingui } from '@lingui/react/macro';
import { useQuery } from '@tanstack/react-query';
import React, { useState } from 'react';
import { ArrowRight, Check } from 'lucide-react';
import { Link } from 'react-router-dom';
import cowHead from '@/assets/linocut-cow-head.svg';
import { appLink, appOrigin } from '@/config/hosts';
import { PriceShelf } from '@/components/domain/PriceShelf';
import type { CardAction, PriceItem } from '@/components/domain/PriceCard';
import { listServicePlans } from '@/api/tenant/subscription';
import { planLimits } from '@/modules/tenant/billing/billingModel';

type LandingPlan = PriceItem & {
  features: string[];
  actionLabel: string;
  href: string;
  priceLabel?: string;
};

const COW_MASK: React.CSSProperties = {
  WebkitMask: `url(${cowHead}) center/100% 100% no-repeat`,
  mask: `url(${cowHead}) center/100% 100% no-repeat`,
};

/**
 * The plans on sale, read from the public catalog (GET /service-plans): name, price, and what each allows (cattle,
 * workers, AI scans and assistant questions a month). Nothing is written here; a new plan shows up on its own.
 */
export const MarketingPricingCarousel: React.FC<{ isDark: boolean }> = ({ isDark }) => {
  const { t } = useLingui();
  const catalog = useQuery({ queryKey: ['public', 'service-plans'], queryFn: listServicePlans });
  const [picked, setPicked] = useState<string | null>(null);
  const plans: LandingPlan[] = (catalog.data ?? [])
    .filter((plan) => plan.defaultPlan || plan.purchasable)
    .map((plan) => {
      const limits = planLimits(plan);
      const months = plan.billingPeriodMonths ?? 1;
      return {
        id: plan.id,
        name: plan.name,
        sub: plan.defaultPlan
          ? t`Gói mặc định khi tạo trại`
          : (plan.billingPeriodMonths ?? 1) === 1
            ? t`Thanh toán hằng tháng`
            : t`Thanh toán mỗi ${months} tháng`,
        price: plan.price,
        billingPeriodMonths: plan.billingPeriodMonths ?? null,
        limits: null,
        priceLabel: plan.price > 0 ? undefined : t`Miễn phí`,
        features: limits
          ? [
              limits.activeCattle != null
                ? t`Tối đa ${limits.activeCattle} con bò`
                : t`Không giới hạn số bò`,
              limits.workerSeats != null
                ? t`${limits.workerSeats} tài khoản nhân viên`
                : t`Không giới hạn nhân viên`,
              ...(limits.aiVisionMonthly != null
                ? [t`${limits.aiVisionMonthly} lượt quét da AI / tháng`]
                : []),
              ...(limits.aiAgentMonthly != null
                ? [t`${limits.aiAgentMonthly} lượt hỏi trợ lý AI / tháng`]
                : []),
            ]
          : [],
        actionLabel: plan.price > 0 ? t`Đăng ký` : t`Bắt đầu miễn phí`,
        href: '/register',
      };
    });
  const selectedId = picked ?? plans.find((p) => p.price > 0)?.id ?? plans[0]?.id ?? '';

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

  const actionOf = (plan: LandingPlan): CardAction => ({ label: plan.actionLabel });
  const priceLabelOf = (plan: LandingPlan) =>
    plan.priceLabel ?? `${plan.price.toLocaleString('vi-VN')} ₫`;

  return (
    <div className={`flex h-[740px] w-full flex-col ${isDark ? 'dark' : ''}`}>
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
                      <b
                        className={`text-[30px] font-extrabold leading-10 tracking-[-0.03em] ${hot ? 'text-brand-ink' : ''}`}
                      >
                        {plan.price.toLocaleString('vi-VN')}
                      </b>
                      <span className={`text-base font-bold ${hot ? 'text-brand-ink' : ''}`}>
                        ₫
                      </span>
                      <span className="ml-1 text-[12.5px] text-ink-muted">{t`/tháng`}</span>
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
