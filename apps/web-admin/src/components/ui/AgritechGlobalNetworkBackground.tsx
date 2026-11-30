import React from 'react';
import cattleNetworkMapLight from '../../assets/global-cattle-network-map.webp';
import cattleNetworkMapDark from '../../assets/global-cattle-network-map-dark.webp';

interface AgritechGlobalNetworkBackgroundProps {
  isDark?: boolean;
}

export const AgritechGlobalNetworkBackground: React.FC<AgritechGlobalNetworkBackgroundProps> = ({
  isDark = false,
}) => {
  return (
    <div className="absolute inset-0 pointer-events-none overflow-hidden select-none z-0">
      {/* 1. BẢN ĐỒ MẠNG LƯỚI NÔNG TRẠI BÒ TOÀN CẦU (CHẾ ĐỘ SÁNG - TONE TRẮNG NHÁ XANH) */}
      <div
        className={`absolute inset-0 bg-cover bg-center transition-opacity duration-700 ease-in-out ${
          isDark ? 'opacity-0' : 'opacity-100'
        }`}
        style={{ backgroundImage: `url(${cattleNetworkMapLight})` }}
      />

      {/* 2. BẢN ĐỒ MẠNG LƯỚI NÔNG TRẠI BÒ TOÀN CẦU (CHẾ ĐỘ TỐI - EMERALD DARK AGRITECH) */}
      <div
        className={`absolute inset-0 bg-cover bg-center transition-opacity duration-700 ease-in-out ${
          isDark ? 'opacity-100' : 'opacity-0'
        }`}
        style={{ backgroundImage: `url(${cattleNetworkMapDark})` }}
      />

      {/* 3. LỚP ĐIỀU HÒA VIỀN MỀM MẠI, KHÔNG BỊ LOÁ, HÒA QUYỆN VÀO VIỀN MÀN HÌNH */}
      <div
        className={`absolute inset-0 transition-colors duration-700 ${
          isDark
            ? 'bg-radial-gradient from-transparent via-transparent to-[#06110c]/80'
            : 'bg-radial-gradient from-transparent via-transparent to-[#d8f1e3]/30'
        }`}
      />
    </div>
  );
};
