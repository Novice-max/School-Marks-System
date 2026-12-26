import { useEffect, useState } from 'react';
import toast from 'react-hot-toast';
import { getTransferLetterInfo, printTransferLetter } from '../../api/client';
import { fmtDate } from '../../pages/records/recordsUi';

const CLASSES = [[-2, 'Playgroup'], [-1, 'PP1'], [0, 'PP2'], ...[1, 2, 3, 4, 5, 6, 7, 8, 9].map(g => [g, `Grade ${g}`])];
const CLASS_NAME = Object.fromEntries(CLASSES);
const monthLabel = (ym) => ym ? new Date(`${ym}-01T00:00:00`).toLocaleDateString('en-GB', { month: 'long', year: 'numeric' }) : '';

/**
 * Prints a learner's school transfer letter. Details the system already knows are filled in
 * automatically; anything it doesn't know (older learners) is asked for once and saved.
 */
export default function TransferLetterDialog({ studentId, s, t, onClose, onPrinted }) {
  const [info, setInfo] = useState(null);
  const [form, setForm] = useState({ dateOfBirth: '', joinedGrade: '', joinedMonth: '', leftMonth: '' });
  const [busy, setBusy] = useState(false);

  useEffect(() => {
    getTransferLetterInfo(studentId).then(r => setInfo(r.data))
      .catch(e => { toast.error(e.response?.data?.message || 'Could not load'); onClose(); });
  }, [studentId, onClose]);

  const needs = (k) => info?.needs.includes(k);
  const ready = info && info.needs.every(k => String(form[k]).trim() !== '');

  const print = async () => {
    setBusy(true);
    try {
      const res = await printTransferLetter(studentId, form);
      const url = URL.createObjectURL(new Blob([res.data], { type: 'application/pdf' }));
      if (!window.open(url, '_blank')) {
        const a = document.createElement('a');
        a.href = url; a.download = `Transfer letter ${info.admissionNumber}.pdf`;
        document.body.appendChild(a); a.click(); a.remove();
      }
      setTimeout(() => URL.revokeObjectURL(url), 60000);
      toast.success('Transfer letter ready');
      onPrinted?.();
      onClose();
    } catch (e) {
      let msg = 'Could not make the letter';
      try { msg = JSON.parse(await e.response.data.text()).message || msg; } catch { /* keep default */ }
      toast.error(msg);
    } finally { setBusy(false); }
  };

  const line = (label, value, key, input) => (
    <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: 12, padding: '9px 0', borderTop: `1px solid ${t.border}`, fontSize: 14 }}>
      <span style={{ color: t.textMuted }}>{label}</span>
      {key && needs(key) ? input : <b style={{ color: t.text, textAlign: 'right' }}>{value || '—'}</b>}
    </div>
  );
  const inp = { ...s.input, width: 190, padding: '7px 10px' };

  return (
    <div onClick={onClose} style={{ position: 'fixed', inset: 0, background: 'rgba(0,0,0,.45)', display: 'grid', placeItems: 'center', zIndex: 1000, padding: 16 }}>
      <div onClick={e => e.stopPropagation()} style={{ ...s.card, borderRadius: 16, padding: 22, width: 'min(480px, 100%)', marginBottom: 0 }}>
        <b style={{ fontSize: 17, color: t.text }}>📄 School transfer letter</b>
        {!info ? <p style={s.empty}>Loading…</p> : (
          <>
            {info.needs.length > 0 && (
              <div style={{ background: t.warningBg, color: t.warningText, border: `1px solid ${t.warningBorder}`, borderRadius: 10, padding: '9px 12px', fontSize: 13, margin: '12px 0 4px' }}>
                The system doesn't know {info.needs.length === 1 ? 'one detail' : 'some details'} for this learner. Fill {info.needs.length === 1 ? 'it' : 'them'} in from the admission register — {info.needs.length === 1 ? 'it is' : 'they are'} saved for next time.
              </div>
            )}
            <div style={{ marginTop: 10 }}>
              {line('Name', info.fullName)}
              {line('Admission No.', info.admissionNumber)}
              {line('Date of birth', fmtDate(info.dateOfBirth), 'dateOfBirth',
                <input type="date" style={inp} value={form.dateOfBirth} onChange={e => setForm({ ...form, dateOfBirth: e.target.value })} />)}
              {line('Joined in class', CLASS_NAME[info.joinedGrade], 'joinedGrade',
                <select style={inp} value={form.joinedGrade} onChange={e => setForm({ ...form, joinedGrade: e.target.value })}>
                  <option value="">Choose…</option>
                  {CLASSES.filter(([g]) => g <= info.gradeLeft).map(([g, n]) => <option key={g} value={g}>{n}</option>)}
                </select>)}
              {line('Joined in', monthLabel(info.joinedMonth), 'joinedMonth',
                <input type="month" style={inp} value={form.joinedMonth} onChange={e => setForm({ ...form, joinedMonth: e.target.value })} />)}
              {line('Left in', monthLabel(info.leftMonth), 'leftMonth',
                <input type="month" style={inp} value={form.leftMonth} onChange={e => setForm({ ...form, leftMonth: e.target.value })} />)}
              {line('Course completed', CLASS_NAME[info.gradeLeft])}
              {info.gradeLeft >= 1 && line('KEMIS No.', info.kemis)}
              {info.gradeLeft >= 3 && line('Assessment No.', info.assessment)}
            </div>
            {info.warnings.map(w => <div key={w} style={{ fontSize: 12.5, color: t.warningText, marginTop: 8 }}>⚠️ {w}</div>)}
            <div style={{ display: 'flex', gap: 10, justifyContent: 'flex-end', marginTop: 18 }}>
              <button style={{ ...s.btnCancel, color: t.text }} onClick={onClose}>Cancel</button>
              <button style={s.btn} disabled={!ready || busy} onClick={print}>{busy ? 'Preparing…' : '🖨️ Print letter'}</button>
            </div>
          </>
        )}
      </div>
    </div>
  );
}
