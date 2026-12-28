import { useEffect, useRef, useState } from 'react';

const KEY = 'santa.export.format';
const readFormat = () => { try { return localStorage.getItem(KEY) || 'xlsx'; } catch { return 'xlsx'; } };
const saveFormat = (f) => { try { localStorage.setItem(KEY, f); } catch { /* private mode: just don't remember */ } };

const BADGE = {
  xlsx: { text: 'XLSX', bg: '#1f6f43', fg: '#d1fae5' },
  pdf:  { text: 'PDF',  bg: '#7f1d1d', fg: '#fee2e2' },
};

/**
 * "⬇ Export" with a ▾ menu (Excel / PDF). Clicking Export uses the last format picked.
 * groups: [{ title, options: [{ format: 'xlsx'|'pdf', label, note, run }] }]; the main button runs the
 * first group's option in the remembered format.
 */
export default function ExportButton({ groups, busy, t }) {
  const [open, setOpen] = useState(false);
  const [format, setFormat] = useState(readFormat);
  const box = useRef(null);

  useEffect(() => {
    if (!open) return;
    const close = (e) => { if (box.current && !box.current.contains(e.target)) setOpen(false); };
    const esc = (e) => { if (e.key === 'Escape') setOpen(false); };
    document.addEventListener('mousedown', close);
    document.addEventListener('keydown', esc);
    return () => { document.removeEventListener('mousedown', close); document.removeEventListener('keydown', esc); };
  }, [open]);

  const main = groups[0]?.options.find(o => o.format === format) || groups[0]?.options[0];
  const pick = (o) => { setFormat(o.format); saveFormat(o.format); setOpen(false); o.run(); };

  const base = { border: 0, color: '#fff', fontWeight: 800, fontSize: 15, cursor: busy ? 'wait' : 'pointer', font: 'inherit' };
  return (
    <div ref={box} style={{ position: 'relative', display: 'inline-flex', marginLeft: 'auto' }}>
      <button disabled={busy || !main} onClick={() => main && pick(main)} title={main ? `${main.label} (${main.format.toUpperCase()})` : ''}
              style={{ ...base, fontWeight: 800, background: t.accent, borderRadius: '10px 0 0 10px', padding: '10px 18px' }}>
        {busy ? 'Preparing…' : `⬇ Export · ${format === 'pdf' ? 'PDF' : 'Excel'}`}
      </button>
      <button disabled={busy} onClick={() => setOpen(o => !o)} aria-label="Choose export format"
              style={{ ...base, background: t.accent, filter: 'brightness(0.85)', borderRadius: '0 10px 10px 0', padding: '10px 12px',
                       borderLeft: '1px solid rgba(0,0,0,0.25)' }}>▾</button>
      {open && (
        <div style={{ position: 'absolute', right: 0, top: 'calc(100% + 8px)', width: 340, zIndex: 50, background: t.surface,
                      border: `1px solid ${t.border}`, borderRadius: 12, boxShadow: '0 12px 30px rgba(0,0,0,0.35)', padding: 6 }}>
          {groups.map(g => (
            <div key={g.title}>
              <div style={{ fontSize: 11, color: t.textMuted, fontWeight: 800, letterSpacing: '0.06em', textTransform: 'uppercase', padding: '8px 10px 4px' }}>{g.title}</div>
              {g.options.map(o => {
                const b = BADGE[o.format];
                const sel = g === groups[0] && o.format === format;
                return (
                  <button key={o.format} onClick={() => pick(o)}
                          style={{ display: 'flex', gap: 12, alignItems: 'center', width: '100%', textAlign: 'left', padding: '9px 10px',
                                   border: 0, borderRadius: 8, cursor: 'pointer', font: 'inherit', color: t.text,
                                   background: sel ? t.surfaceAlt || 'rgba(127,127,127,0.12)' : 'transparent' }}>
                    <span style={{ width: 34, height: 34, borderRadius: 8, display: 'inline-flex', alignItems: 'center', justifyContent: 'center',
                                   fontWeight: 900, fontSize: 11, background: b.bg, color: b.fg, flexShrink: 0 }}>{b.text}</span>
                    <span style={{ flex: 1 }}>
                      <span style={{ display: 'block', fontWeight: 700, fontSize: 14 }}>{o.label}</span>
                      <span style={{ display: 'block', fontSize: 12, color: t.textMuted }}>{o.note}</span>
                    </span>
                    {sel && <span style={{ color: t.accent, fontWeight: 900 }}>✓</span>}
                  </button>
                );
              })}
            </div>
          ))}
        </div>
      )}
    </div>
  );
}
