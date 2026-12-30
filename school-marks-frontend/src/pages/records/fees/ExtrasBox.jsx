import { useEffect, useRef, useState } from 'react';
import toast from 'react-hot-toast';
import { setFeeExtras } from '../../../api/client';
import { ksh, errorText } from './feesUi';

/**
 * The small box that opens from a learner's Extras figure: one line per extra (name + amount),
 * add / change / remove, then Save. Each extra prints as its own line on the learner's invoice.
 */
export default function ExtrasBox({ row, year, term, className, names, anchor, onClose, onSaved, s, t }) {
  const [lines, setLines] = useState(() => (row.extras || []).map(e => ({ name: e.name, amount: String(e.amount) })));
  const [add, setAdd] = useState({ name: '', amount: '' });
  const [saving, setSaving] = useState(false);
  const box = useRef(null);
  const addName = useRef(null);

  useEffect(() => {
    const esc = (e) => { if (e.key === 'Escape') onClose(); };
    const out = (e) => { if (box.current && !box.current.contains(e.target)) onClose(); };
    document.addEventListener('keydown', esc);
    document.addEventListener('mousedown', out);
    return () => { document.removeEventListener('keydown', esc); document.removeEventListener('mousedown', out); };
  }, [onClose]);
  useEffect(() => { if (!lines.length) addName.current?.focus(); }, []);   // eslint-disable-line react-hooks/exhaustive-deps

  const num = (v) => Math.round(Number(String(v).replace(/,/g, '')) || 0);
  const pending = add.name.trim() && num(add.amount) > 0 ? [{ name: add.name.trim(), amount: add.amount }] : [];
  const all = [...lines, ...pending];
  const total = all.reduce((a, l) => a + num(l.amount), 0);

  const addLine = () => {
    if (!add.name.trim()) { toast.error('Type the name of the extra'); return; }
    if (num(add.amount) <= 0) { toast.error('Enter the amount'); return; }
    if (lines.some(l => l.name.trim().toLowerCase() === add.name.trim().toLowerCase())) { toast.error(`${add.name.trim()} is already listed`); return; }
    setLines([...lines, { name: add.name.trim(), amount: add.amount }]);
    setAdd({ name: '', amount: '' });
    addName.current?.focus();
  };

  const save = async () => {
    setSaving(true);
    try {
      await setFeeExtras(row.studentId, { academicYear: year, term, extras: all.map(l => ({ name: l.name, amount: l.amount })) });
      toast.success(all.length ? `Extras saved for ${row.fullName}` : `Extras removed for ${row.fullName}`);
      onSaved();
    } catch (e) { toast.error(await errorText(e, 'Could not save the extras')); }
    finally { setSaving(false); }
  };

  const input = { ...s.input, padding: '8px 10px', boxSizing: 'border-box' };
  const top = Math.min(anchor.bottom + 6, window.innerHeight - 440);
  const left = Math.max(12, Math.min(anchor.right - 420, window.innerWidth - 440));
  const unused = (names || []).filter(n => !all.some(l => l.name.trim().toLowerCase() === n.toLowerCase()));

  return (
    <div ref={box} style={{ position: 'fixed', top, left, width: 420, zIndex: 60, background: t.surface, border: `1px solid ${t.border}`,
                            borderRadius: 14, boxShadow: '0 16px 40px rgba(0,0,0,0.4)', padding: 14 }}>
      <div style={{ fontWeight: 800, fontSize: 15 }}>Extras · {row.fullName} ({row.admissionNumber})</div>
      <div style={{ fontSize: 12, color: t.textMuted, marginBottom: 10 }}>
        {className} · Term {term} {year} · each extra prints as its own line on the invoice and is added to the total
      </div>

      {lines.map((l, i) => (
        <div key={i} style={{ display: 'flex', gap: 8, marginBottom: 8, alignItems: 'center' }}>
          <input style={{ ...input, flex: 1 }} value={l.name} maxLength={40}
                 onChange={e => setLines(lines.map((x, k) => k === i ? { ...x, name: e.target.value } : x))} />
          <input style={{ ...input, width: 110, textAlign: 'right' }} value={l.amount} inputMode="numeric"
                 onChange={e => setLines(lines.map((x, k) => k === i ? { ...x, amount: e.target.value } : x))} />
          <button title="Remove" onClick={() => setLines(lines.filter((_, k) => k !== i))}
                  style={{ border: 0, background: 'transparent', color: t.danger, fontWeight: 900, cursor: 'pointer', fontSize: 16, padding: '0 4px' }}>✕</button>
        </div>
      ))}

      <div style={{ display: 'flex', gap: 8, marginBottom: 6, alignItems: 'center' }}>
        <input ref={addName} style={{ ...input, flex: 1 }} placeholder="Name of extra (e.g. Swimming)" value={add.name} maxLength={40}
               onChange={e => setAdd({ ...add, name: e.target.value })} onKeyDown={e => { if (e.key === 'Enter') addLine(); }} />
        <input style={{ ...input, width: 110, textAlign: 'right' }} placeholder="Amount" inputMode="numeric" value={add.amount}
               onChange={e => setAdd({ ...add, amount: e.target.value })} onKeyDown={e => { if (e.key === 'Enter') addLine(); }} />
        <button style={{ ...s.btn, padding: '8px 12px', whiteSpace: 'nowrap' }} onClick={addLine}>+ Add</button>
      </div>
      {unused.length > 0 && <>
        <div style={{ fontSize: 12, color: t.textMuted, marginTop: 6 }}>Used this term:</div>
        <div style={{ display: 'flex', gap: 6, flexWrap: 'wrap', margin: '6px 0 10px' }}>
          {unused.map(n => (
            <button key={n} onClick={() => { setAdd({ ...add, name: n }); addName.current?.focus(); }}
                    style={{ fontSize: 12, border: `1px solid ${t.border}`, borderRadius: 999, padding: '3px 10px', background: 'transparent', color: t.text, cursor: 'pointer', font: 'inherit' }}>
              {n}
            </button>
          ))}
        </div>
      </>}

      <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', borderTop: `1px solid ${t.border}`, paddingTop: 10, marginTop: 6 }}>
        <span style={{ fontWeight: 800 }}>Extras total <span style={{ marginLeft: 10 }}>{ksh(total)}</span></span>
        <span style={{ display: 'flex', gap: 8 }}>
          <button style={{ ...s.btnCancel, color: t.text, padding: '8px 14px' }} onClick={onClose}>Cancel</button>
          <button style={{ ...s.btn, padding: '8px 16px' }} disabled={saving} onClick={save}>{saving ? 'Saving…' : 'Save'}</button>
        </span>
      </div>
    </div>
  );
}
