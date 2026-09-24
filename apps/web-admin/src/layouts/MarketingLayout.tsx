import React from 'react';
import { Outlet } from 'react-router-dom';

export const MarketingLayout: React.FC = () => {
  return (
    <div className="min-h-screen bg-[#070b09] text-zinc-100 flex flex-col font-sans selection:bg-emerald-500 selection:text-white">
      <Outlet />
    </div>
  );
};
