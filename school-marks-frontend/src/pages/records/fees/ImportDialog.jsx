import { useState } from 'react';
import toast from 'react-hot-toast';
import { importInvoice, findLearners } from '../../../api/client';
import { ksh, errorText } from './feesUi';

/** Picks one of our learners for a row the system couldn't match. */
function LearnerPick({ value, onChange, s, t }) {
  const [q, setQ] = useState('');
  const [hits, setHits] = useState([]);
  const search = async (text) => {
    setQ(text);
    if (text.trim().length < 2) { setHits([]); return; }
    try { const r = await findLearners(text.trim()); setHits((r.data.results || r.data || []).slice(0, 6)); } catch { setHits([]); }
  };
  if (value && value.id) return (
    <span style={{ fontWeight: 700, color: t.successText }}>→ {value.label}{' '}
      <button onClick={() => onChange(undefined)} style={{ ...s.resetBtn, padding: '2px 8px', fontSize: 12 }}>change</button></span>
  );
  if (value && value.id === 0) return (
    <span style={{ color: t.textMuted }}>Skipped <button onClick={() => onChange(undefined)} style={{ ...s.resetBtn, padding: '2px 8px', fontSize: 12 }}>undo</button></span>
  );
  return (
    <span style={{ position: 'relative', display: 'inline-flex', gap: 6 }}>
      <input style={{ ...s.input, width: 200, padding: '6px 8px' }} placeholder="Search our learner…" value={q} onChange={e => search(e.target.value)} />
      <button onClick={() => onChange({ id: 0 })} style={{ ...s.resetBtn, padding: '4px 10px', fontSize: 12 }}>Skip row</button>
      {hits.length > 0 && (
        <div style={{ position: 'absolute', top: '100%', left: 0, zIndex: 5, background: t.surface, border: `1px solid ${t.border}`, borderRadius: 8, minWidth: 260, boxShadow: '0 8px 20px rgba(0,0,0,.25)' }}>
          {hits.map(h => (
            <div key={h.studentId} onClick={() => { onChange({ id: h.studentId, label: `${h.admissionNumber} ${h.fullName}` }); setHits([]); setQ(''); }}
                 style={{ padding: '8px 10px', cursor: 'pointer', fontSize: 13, color: t.text, borderBottom: `1px solid ${t.border}` }}>
              {h.admissionNumber} · {h.fullName}
            </div>))}
        </div>
      )}
    </span>
  );
}

/**
 * Import an invoice Excel for a term (same layout as the school's file). Step 1 reads it and
 * shows every match, skip and warning; nothing is saved until "Import" is pressed.
 */
export default function ImportDialog({ year, term, onClose, onDone, s, t }) {
  const [file, setFile] = useState(null);
  const [preview, setPreview] = useState(null);
  const [picks, setPicks] = useState({});
  const [busy, setBusy] = useState(false);

  const matches = () => Object.fromEntries(Object.entries(picks).filter(([, v]) => v).map(([k, v]) => [k, v.id]));

  const check = async (f = file) => {
    if (!f) return;
    setBusy(true);
    try { setPreview((await importInvoice(year, term, f, false, matches())).data); }
    catch (e) { toast.error(await errorText(e, 'Could not read the file')); setPreview(null); }
    finally { setBusy(false); }
  };

  const apply = async () => {
    setBusy(true);
    try {
      const r = (await importInvoice(year, term, file, true, matches())).data;
      toast.success(`Invoice imported: ${r.matched.length} learners, KSh ${ksh(r.totalCharged)}`);
      onDone();
      onClose();
    } catch (e) { toast.error(await errorText(e, 'Import failed — nothing was saved')); }
    finally { setBusy(false); }
  };

  const unresolved = preview ? preview.unmatched.filter(u => !picks[u.where]).length : 0;
  const nameOnly = preview ? preview.matched.filter(m => m.how.startsWith('name only')) : [];
  const box = { border: `1px solid ${t.border}`, borderRadius: 10, padding: '10px 12px', marginTop: 10, fontSize: 13.5, color: t.text };

  return (
    <div onClick={onClose} style={{ position: 'fixed', inset: 0, background: 'rgba(0,0,0,.5)', display: 'grid', placeItems: 'center', zIndex: 1000, padding: 16 }}>
      <div onClick={e => e.stopPropagation()} style={{ ...s.card, borderRadius: 16, padding: 22, width: 'min(860px, 100%)', maxHeight: '90vh', overflowY: 'auto', marginBottom: 0 }}>
        <b style={{ fontSize: 17, color: t.text }}>⬆️ Import invoice Excel · Term {term} {year}</b>
        <p style={{ color: t.textMuted, fontSize: 13.5, margin: '6px 0 12px' }}>
          Use the school's invoice file: one sheet per class with NO, ADM, PUPIL'S NAME, BBF, the items, AMOUNT INVOICE, AMOUNT PAID, BALANCE DUE.
          Only the items are taken; payments always come from the receipts. Learners are matched to <b>our</b> admission numbers.
        </p>
        <input type="file" accept=".xlsx" onChange={e => { const f = e.target.files?.[0]; setFile(f); setPreview(null); setPicks({}); if (f) check(f); }} />
        {busy && <p style={{ color: t.textMuted }}>Reading…</p>}

        {preview && (
          <>
            <div style={{ ...box, display: 'flex', gap: 22, flexWrap: 'wrap' }}>
              <span>Rows read: <b>{preview.rowsRead}</b></span>
              <span>Matched: <b style={{ color: t.successText }}>{preview.matched.length}</b></span>
              <span>Not matched: <b style={{ color: unresolved ? t.danger : t.text }}>{preview.unmatched.length}</b></span>
              <span>Total to invoice: <b>KSh {ksh(preview.totalCharged)}</b></span>
            </div>
            {preview.learnersAlreadyInvoiced > 0 && (
              <div style={{ ...box, background: t.warningBg, color: t.warningText, borderColor: t.warningBorder }}>
                {preview.learnersAlreadyInvoiced} learners already have a Term {term} invoice. Importing <b>replaces</b> the invoice of every learner in the file.
              </div>
            )}
            {preview.unmatched.length > 0 && (
              <div style={box}>
                <b>Rows we couldn't match — pick the learner or skip the row:</b>
                {preview.unmatched.map(u => (
                  <div key={u.where} style={{ display: 'flex', gap: 12, alignItems: 'center', flexWrap: 'wrap', padding: '8px 0', borderTop: `1px solid ${t.border}` }}>
                    <span style={{ minWidth: 300 }}>{u.where}: <b>{u.adm} {u.name}</b> <span style={{ color: t.textMuted }}>· invoiced {ksh(u.invoiced)}</span></span>
                    <LearnerPick value={picks[u.where]} onChange={v => setPicks(p => ({ ...p, [u.where]: v }))} s={s} t={t} />
                  </div>))}
              </div>
            )}
            {nameOnly.length > 0 && (
              <div style={box}>
                <b>Matched by name only — check these are the same learners:</b>
                {nameOnly.map(m => <div key={m.studentId} style={{ padding: '4px 0' }}>File <b>{m.file}</b> → ours <b>{m.ours}</b></div>)}
              </div>
            )}
            {preview.warnings.length > 0 && (
              <div style={{ ...box, background: t.warningBg, color: t.warningText, borderColor: t.warningBorder }}>
                <b>For the manager:</b>
                {preview.warnings.map((w, i) => <div key={i} style={{ padding: '3px 0' }}>⚠️ {w.where}: {w.text}</div>)}
              </div>
            )}
            {preview.skipped.length > 0 && (
              <div style={{ ...box, color: t.textMuted }}>
                <b>Skipped:</b> {preview.skipped.map((x, i) => <div key={i}>{x}</div>)}
              </div>
            )}
          </>
        )}

        <div style={{ display: 'flex', gap: 10, justifyContent: 'flex-end', marginTop: 16 }}>
          <button style={{ ...s.btnCancel, color: t.text }} onClick={onClose}>Cancel</button>
          {preview && Object.keys(picks).length > 0 && <button style={{ ...s.btnCancel, color: t.text }} disabled={busy} onClick={() => check()}>Check again</button>}
          <button style={s.btn} disabled={!preview || busy || unresolved > 0} onClick={apply}>
            {unresolved > 0 ? `${unresolved} row(s) still to match or skip` : `Import into Term ${term} ${year}`}
          </button>
        </div>
      </div>
    </div>
  );
}
