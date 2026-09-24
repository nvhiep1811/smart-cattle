export type PlanTier = 'TRIAL' | 'STARTER_200K' | 'PRO_500K' | 'ENTERPRISE';

export interface PlanLimit {
  maxUsers: number;       // Số tài khoản tối đa (VD: gói 500k -> 10 acc)
  maxCattle: number;      // Số đầu bò tối đa (VD: 200 con)
  maxBarns: number;       // Số chuồng trại tối đa
  aiScansPerMonth: number;// Lượt quét bệnh AI
  allowDataExport: boolean;
  prioritySupport: boolean;
}

export interface SubscriptionPlan {
  id: string;
  code: PlanTier;
  name: string;
  priceVND: number;      // 500000
  billingCycle: 'MONTHLY' | 'YEARLY';
  description: string;
  isPopular?: boolean;
  limits: PlanLimit;
  features: string[];
}

export interface TenantSubscription {
  planId: string;
  planCode: PlanTier;
  planName: string;
  priceVND: number;
  status: 'ACTIVE' | 'EXPIRED' | 'PAST_DUE' | 'CANCELLED';
  startDate: string;
  expiresDate: string;
  autoRenew: boolean;
  limits: PlanLimit;
  usage: {
    userCount: number;      // VD: Đang dùng 4/10
    cattleCount: number;    // VD: Đang dùng 85/200
    barnCount: number;      // VD: Đang dùng 4/10
    aiScansUsedThisMonth: number;
  };
}
