import React, { useState, useRef, useEffect } from 'react';
import { Globe, Check } from 'lucide-react';
import { useLanguage } from '../../hooks/useLanguage';

interface LanguageSwitcherProps {
  isDark?: boolean;
}

export const LanguageSwitcher: React.FC<LanguageSwitcherProps> = ({ isDark = false }) => {
  const { language, setLanguage } = useLanguage();
  const [isOpen, setIsOpen] = useState(false);
  const dropdownRef = useRef<HTMLDivElement>(null);

  useEffect(() => {
    const handleClickOutside = (event: MouseEvent) => {
      if (dropdownRef.current && !dropdownRef.current.contains(event.target as Node)) {
        setIsOpen(false);
      }
    };
    document.addEventListener('mousedown', handleClickOutside);
    return () => document.removeEventListener('mousedown', handleClickOutside);
  }, []);

  return (
    <div className="relative inline-block" ref={dropdownRef}>
      <button
        type="button"
        onClick={() => setIsOpen((prev) => !prev)}
        className={`h-8 px-2.5 rounded-full border transition-all cursor-pointer inline-flex items-center gap-1.5 text-xs font-bold ${
          isDark
            ? 'bg-zinc-800 border-zinc-700 text-zinc-200 hover:bg-zinc-700'
            : 'bg-zinc-100 border-zinc-200 text-zinc-700 hover:bg-zinc-200'
        }`}
        title={language === 'vi' ? 'Đổi ngôn ngữ (Switch language)' : 'Change language'}
      >
        <Globe className="w-3.5 h-3.5 text-[#00875a] dark:text-emerald-400 shrink-0" />
        <span className="font-mono text-[11px] tracking-wider uppercase">{language}</span>
      </button>

      {/* Popover Menu chuyển ngôn ngữ */}
      {isOpen && (
        <div
          className={`absolute right-0 mt-2 w-36 rounded-2xl border shadow-xl py-1.5 z-50 animate-in fade-in zoom-in-95 duration-150 ${
            isDark
              ? 'bg-[#0f1714] border-zinc-800 text-zinc-200 shadow-black/70'
              : 'bg-white border-zinc-100 text-zinc-800 shadow-emerald-950/15'
          }`}
        >
          <button
            type="button"
            onClick={() => {
              setLanguage('vi');
              setIsOpen(false);
            }}
            className={`w-full flex items-center justify-between px-3 py-2 text-xs font-semibold cursor-pointer transition-colors ${
              language === 'vi'
                ? isDark
                  ? 'bg-emerald-950/40 text-emerald-400 font-bold'
                  : 'bg-emerald-50 text-[#00875a] font-bold'
                : isDark
                  ? 'hover:bg-zinc-800/80 text-zinc-300'
                  : 'hover:bg-zinc-50 text-zinc-700'
            }`}
          >
            <span className="flex items-center gap-2">
              <span className="text-sm">🇻🇳</span>
              <span>Tiếng Việt</span>
            </span>
            {language === 'vi' && (
              <Check className="w-3.5 h-3.5 text-[#00875a] dark:text-emerald-400" />
            )}
          </button>

          <button
            type="button"
            onClick={() => {
              setLanguage('en');
              setIsOpen(false);
            }}
            className={`w-full flex items-center justify-between px-3 py-2 text-xs font-semibold cursor-pointer transition-colors ${
              language === 'en'
                ? isDark
                  ? 'bg-emerald-950/40 text-emerald-400 font-bold'
                  : 'bg-emerald-50 text-[#00875a] font-bold'
                : isDark
                  ? 'hover:bg-zinc-800/80 text-zinc-300'
                  : 'hover:bg-zinc-50 text-zinc-700'
            }`}
          >
            <span className="flex items-center gap-2">
              <span className="text-sm">🇬🇧</span>
              <span>English</span>
            </span>
            {language === 'en' && (
              <Check className="w-3.5 h-3.5 text-[#00875a] dark:text-emerald-400" />
            )}
          </button>
        </div>
      )}
    </div>
  );
};
