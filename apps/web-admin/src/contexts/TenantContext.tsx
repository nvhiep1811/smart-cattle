import React, { useState, useEffect } from 'react';
import type { Farm } from '../types/tenant';
import { TenantContext } from './tenant-context';

// Trang trại mẫu sử dụng gói 500k (tối đa 10 tài khoản)
const INITIAL_FARM: Farm = {
  id: 'farm_bavi_001',
  name: 'Trang Trại Bò Thịt Ba Vì EcoFarm',
  code: 'BV-ECO-01',
  slug: 'ba-vi-ecofarm',
  address: 'Khu 4, Xã Vân Hòa, Huyện Ba Vì, Hà Nội',
  province: 'Hà Nội',
  ownerName: 'Nguyễn Văn Hiệp',
  ownerPhone: '0988 123 456',
  ownerEmail: 'chutrai.bavi@smartcattle.vn',
  createdAt: '2026-01-15T08:00:00Z',
  status: 'ACTIVE',
  subscription: {
    planId: 'plan_pro_500k',
    planCode: 'PRO_500K',
    planName: 'Gói Tiêu Chuẩn Nông Trại (500.000 đ/tháng)',
    priceVND: 500000,
    status: 'ACTIVE',
    startDate: '2026-02-01T00:00:00Z',
    expiresDate: '2026-08-31T23:59:59Z',
    autoRenew: true,
    limits: {
      maxUsers: 10,       // ĐÚNG MÔ HÌNH: Gói 500k cho phép tối đa 10 tài khoản
      maxCattle: 200,     // Tối đa 200 con bò
      maxBarns: 8,        // Tối đa 8 dãy chuồng
      aiScansPerMonth: 500,
      allowDataExport: true,
      prioritySupport: true,
    },
    usage: {
      userCount: 8,       // Đang dùng 8/10 tài khoản
      cattleCount: 142,   // Đang dùng 142/200 con bò
      barnCount: 5,       // Đang dùng 5/8 chuồng
      aiScansUsedThisMonth: 184,
    },
  },
};

export const TenantProvider: React.FC<{ children: React.ReactNode }> = ({ children }) => {
  const [farm, setFarm] = useState<Farm | null>(() => {
    const saved = localStorage.getItem('smartcattle_current_farm');
    return saved ? JSON.parse(saved) : INITIAL_FARM;
  });
  const [isLoading, setIsLoading] = useState(false);

  useEffect(() => {
    if (farm) {
      localStorage.setItem('smartcattle_current_farm', JSON.stringify(farm));
    }
  }, [farm]);

  // Kiểm tra hạn mức thêm nhân viên (Gói 500k cho tối đa 10 acc)
  const canAddStaff = farm
    ? farm.subscription.usage.userCount < farm.subscription.limits.maxUsers
    : false;

  // Kiểm tra hạn mức thêm bò
  const canAddCattle = farm
    ? farm.subscription.usage.cattleCount < farm.subscription.limits.maxCattle
    : false;

  const refreshTenantInfo = async () => {
    setIsLoading(true);
    await new Promise((res) => setTimeout(res, 300));
    setIsLoading(false);
  };

  const updateUsage = (type: 'user' | 'cattle' | 'scan', delta: number) => {
    if (!farm) return;
    setFarm((prev) => {
      if (!prev) return null;
      const currentUsage = prev.subscription.usage;
      const newUsage = { ...currentUsage };

      if (type === 'user') {
        newUsage.userCount = Math.max(1, currentUsage.userCount + delta);
      } else if (type === 'cattle') {
        newUsage.cattleCount = Math.max(0, currentUsage.cattleCount + delta);
      } else if (type === 'scan') {
        newUsage.aiScansUsedThisMonth = Math.max(0, currentUsage.aiScansUsedThisMonth + delta);
      }

      return {
        ...prev,
        subscription: {
          ...prev.subscription,
          usage: newUsage,
        },
      };
    });
  };

  return (
    <TenantContext.Provider
      value={{
        currentFarm: farm,
        subscription: farm?.subscription || null,
        isLoading,
        canAddStaff,
        canAddCattle,
        refreshTenantInfo,
        updateUsage,
      }}
    >
      {children}
    </TenantContext.Provider>
  );
};
