import { createContext, useContext, useState, useEffect, useMemo } from 'react';

const ThemeContext = createContext(null);

const lightTokens = {
  bg: '#F7F7F5', surface: '#FFFFFF', surfaceAlt: '#EEEDFE', rowAlt: '#F9F9F7',
  text: '#2C2C2A', textMuted: '#6E6E6B', textFaint: '#9C9C97',
  accent: '#534AB7', accentHover: '#443D9E', accentSubtle: '#EEEDFE',
  inputBg: '#FFFFFF', inputBorder: '#E0E0DC',
  border: '#E8E8E5', shadow: 'rgba(0,0,0,.06)', shadowHeavy: 'rgba(0,0,0,.12)', overlay: 'rgba(0,0,0,.35)',
  sidebarBg: '#FFFFFF', sidebarText: '#2C2C2A', sidebarMuted: '#6E6E6B',
  sidebarActive: '#EEEDFE', sidebarBorder: '#E8E8E5',
  topbarBg: '#FFFFFF', notifDot: '#D93025',
  danger: '#D93025', dangerBg: 'rgba(217,48,37,.08)', dangerBorder: '#FCA5A5',
  successText: '#16a34a', successBg: '#dcfce7', successBorder: '#86EFAC',
  warningText: '#92400e', warningBg: '#fef3c7', warningBorder: '#FCD34D',
  infoText: '#2563eb', infoBg: '#dbeafe', infoBorder: '#93C5FD',
  chartGrid: '#E8E8E5', chartText: '#6E6E6B',
};

const darkTokens = {
  bg: '#1C1C1E', surface: '#242426', surfaceAlt: '#26215C', rowAlt: '#2A2A2C',
  text: '#E5E5E3', textMuted: '#9C9C97', textFaint: '#6E6E6B',
  accent: '#AFA9EC', accentHover: '#C4BFFA', accentSubtle: '#26215C',
  inputBg: '#2C2C2E', inputBorder: '#3A3A3C',
  border: '#333336', shadow: 'rgba(0,0,0,.25)', shadowHeavy: 'rgba(0,0,0,.4)', overlay: 'rgba(0,0,0,.55)',
  sidebarBg: '#1C1C1E', sidebarText: '#E5E5E3', sidebarMuted: '#9C9C97',
  sidebarActive: '#26215C', sidebarBorder: '#333336',
  topbarBg: '#242426', notifDot: '#FF6B6B',
  danger: '#FF6B6B', dangerBg: 'rgba(255,107,107,.1)', dangerBorder: 'rgba(255,107,107,.3)',
  successText: '#4ade80', successBg: 'rgba(34,197,94,.12)', successBorder: 'rgba(74,222,128,.3)',
  warningText: '#fbbf24', warningBg: 'rgba(234,179,8,.12)', warningBorder: 'rgba(251,191,36,.3)',
  infoText: '#a5b4fc', infoBg: 'rgba(99,102,241,.12)', infoBorder: 'rgba(165,180,252,.3)',
  chartGrid: '#333336', chartText: '#9C9C97',
};

const STORAGE_KEY = 'santa-ana-theme';

export function ThemeProvider({ children }) {
  const [mode, setMode] = useState(() => {
    try {
      const saved = localStorage.getItem(STORAGE_KEY);
      if (saved === 'light' || saved === 'dark') return saved;
    } catch { /* noop */ }
    return 'light';
  });

  const tokens = mode === 'dark' ? darkTokens : lightTokens;
  const isDark = mode === 'dark';

  useEffect(() => {
    try { localStorage.setItem(STORAGE_KEY, mode); } catch { /* noop */ }
  }, [mode]);

  useEffect(() => {
    document.body.style.backgroundColor = tokens.bg;
    document.body.style.color = tokens.text;
    document.body.style.margin = '0';
    document.body.style.transition = 'background-color 0.3s ease, color 0.3s ease';
  }, [tokens.bg, tokens.text]);

  const toggleTheme = () => setMode(m => (m === 'light' ? 'dark' : 'light'));

  const value = useMemo(() => ({ mode, isDark, tokens, toggleTheme }), [mode, isDark, tokens]);

  return <ThemeContext.Provider value={value}>{children}</ThemeContext.Provider>;
}

export function useTheme() {
  const ctx = useContext(ThemeContext);
  if (!ctx) throw new Error('useTheme must be used within ThemeProvider');
  return ctx;
}
/* ─── School office look (secretary) ───
 * Same light/dark tokens with a teal accent, so the office side is visibly
 * its own area. Wraps a subtree; the user's light/dark choice still applies. */
const officeLight = {
  accent: '#0F766E', accentHover: '#115E59', accentSubtle: '#E6F4F1',
  surfaceAlt: '#E6F4F1', sidebarActive: '#E6F4F1',
};
const officeDark = {
  accent: '#14B8A6', accentHover: '#2DD4BF', accentSubtle: '#134E4A',
  surfaceAlt: '#134E4A', sidebarActive: '#134E4A',
};

export function OfficeTheme({ active, children }) {
  const ctx = useTheme();
  const value = useMemo(
    () => (active ? { ...ctx, office: true, tokens: { ...ctx.tokens, ...(ctx.isDark ? officeDark : officeLight) } } : ctx),
    [active, ctx],
  );
  return <ThemeContext.Provider value={value}>{children}</ThemeContext.Provider>;
}
