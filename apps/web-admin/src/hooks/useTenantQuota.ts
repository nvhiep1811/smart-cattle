import { useLingui } from '@lingui/react/macro';
import { useTenant } from './useTenant';

export const useTenantQuota = () => {
  const { t } = useLingui();
  const { subscription, currentFarm, updateUsage } = useTenant();

  if (!subscription) {
    return {
      hasSubscription: false,
      planName: t`Chưa có gói cước`,
      maxUsers: 0,
      usedUsers: 0,
      remainingUsers: 0,
      userPercentage: 0,
      canAddStaff: false,
      maxCattle: 0,
      usedCattle: 0,
      remainingCattle: 0,
      cattlePercentage: 0,
      canAddCattle: false,
      updateUsage,
    };
  }

  const { limits, usage, planName, planCode, priceVND, expiresDate } = subscription;

  const usedUsers = usage.userCount;
  const maxUsers = limits.maxUsers;
  const remainingUsers = Math.max(0, maxUsers - usedUsers);
  const userPercentage = Math.min(100, Math.round((usedUsers / maxUsers) * 100));

  const usedCattle = usage.cattleCount;
  const maxCattle = limits.maxCattle;
  const remainingCattle = Math.max(0, maxCattle - usedCattle);
  const cattlePercentage = Math.min(100, Math.round((usedCattle / maxCattle) * 100));

  return {
    hasSubscription: true,
    planCode,
    planName,
    priceVND,
    expiresDate,
    farmName: currentFarm?.name || '',
    // User Quota
    maxUsers,
    usedUsers,
    remainingUsers,
    userPercentage,
    canAddStaff: usedUsers < maxUsers,
    isUserQuotaFull: usedUsers >= maxUsers,
    isUserQuotaNearLimit: userPercentage >= 80,
    // Cattle Quota
    maxCattle,
    usedCattle,
    remainingCattle,
    cattlePercentage,
    canAddCattle: usedCattle < maxCattle,
    // Actions
    updateUsage,
  };
};
