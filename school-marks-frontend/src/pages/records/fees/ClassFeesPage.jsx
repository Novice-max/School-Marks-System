import { useCallback, useEffect, useRef, useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import toast from 'react-hot-toast';
import { usePageStyles } from '../../../styles/pageStyles';
import { getFeeLearners, getFeeReceipts, addFeeReceipt, updateFeeReceipt, deleteFeeReceipt, getBlackBookPdf } from '../../../api/client';
import { ksh, bal, METHODS, METHOD_NAME, MatchChip } from './feesUi';

const emptyForm = (keep = {}) => ({ receiptNo: '', amount: '', reference: '', date: keep.date || '', method: keep.method || 'MPESA_PAYBILL' });

/**
 * One class, one term. Open a learner, type each paper receipt (number, date, amount),
 * press Enter. The chip turns green when the receipts add up to the manager's Excel "paid".
 */
export default function ClassFeesPage() {
  const s = usePageStyles();
  const t = s.tokens;
  const { year, term, classId } = useParams();
  const [rows, setRows] = useState(null);
  const [open, setOpen] = useState(null);           // studentId being entered
  const [receipts, setReceipts] = useState([]);
  const [form, setForm] = useState(emptyForm());
  const [saving, setSaving] = useState(false);
  const [cancelMode, setCancelMode] = useState(false);
  const [cancelForm, setCancelForm] = useState({ receiptNo: '', cancelReason: 'Spoilt' });
  const noRef = useRef(null);
  const [edit, setEdit] = useState(null);       // receipt being corrected: { receiptId, receiptNo, date, amount, method, reference, term }

  const saveEdit = async () => {
    try {
      await updateFeeReceipt(edit.receiptId, { ...edit, studentId: open, academicYear: year, term: Number(edit.term) });
      toast.success(`Receipt ${edit.receiptNo} corrected`);
      setEdit(null);
      await Promise.all([loadReceipts(open), load()]);
    } catch (err) { toast.error(err.response?.data?.message || 'Could not save'); }
  };

  const load = useCallback(() => getFeeLearners(year, term, classId).then(r => setRows(r.data))
    .catch(e => toast.error(e.response?.data?.message || 'Could not load the class')), [year, term, classId]);
  useEffect(() => { load(); }, [load]);

  const loadReceipts = useCallback((id) => getFeeReceipts(id, year, term).then(r => setReceipts(r.data)), [year, term]);

  const openLearner = (id) => {
    if (open === id) { setOpen(null); return; }
    setOpen(id); setReceipts([]); setCancelMode(false); setEdit(null);
    setForm(f => emptyForm(f));
    loadReceipts(id);
    setTimeout(() => noRef.current?.focus(), 50);
  };

  const add = async (e) => {
    e.preventDefault();
    setSaving(true);
    try {
      await addFeeReceipt({ ...form, studentId: open, academicYear: year, term: Number(term) });
      toast.success(`Receipt ${form.receiptNo} saved`);
      setForm(f => emptyForm(f));                    // keep date and method for the next one
      await Promise.all([loadReceipts(open), load()]);
      noRef.current?.focus();
    } catch (err) { toast.error(err.response?.data?.message || 'Could not save'); }
    finally { setSaving(false); }
  };

  const remove = async (r) => {
    if (!window.confirm(`Delete receipt ${r.receiptNo} (${ksh(r.amount)})? Only do this if it was typed by mistake.`)) return;
    try { await deleteFeeReceipt(r.receiptId); toast.success('Receipt deleted'); await Promise.all([loadReceipts(open), load()]); }
    catch (err) { toast.error(err.response?.data?.message || 'Could not delete'); }
  };

  const addCancelled = async (e) => {
    e.preventDefault();
    try {
      await addFeeReceipt({ ...cancelForm, cancelled: true, academicYear: year, term: Number(term) });
      toast.success(`Receipt ${cancelForm.receiptNo} recorded as cancelled`);
      setCancelForm({ receiptNo: '', cancelReason: 'Spoilt' }); setCancelMode(false);
    } catch (err) { toast.error(err.response?.data?.message || 'Could not save'); }
  };

  const [printing, setPrinting] = useState(false);
  const printBook = async () => {
    setPrinting(true);
    try {
      const res = await getBlackBookPdf(year, classId);
      const url = URL.createObjectURL(new Blob([res.data], { type: 'application/pdf' }));
      if (!window.open(url, '_blank')) {
        const a = document.createElement('a');
        a.href = url; a.download = `Black book ${className} ${year}.pdf`;
        document.body.appendChild(a); a.click(); a.remove();
      }
      setTimeout(() => URL.revokeObjectURL(url), 60000);
    } catch (e) {
      let msg = 'Could not make the black book';
      try { msg = JSON.parse(await e.response.data.text()).message || msg; } catch { /* keep default */ }
      toast.error(msg);
    } finally { setPrinting(false); }
  };

  const next = () => {
    const i = rows.findIndex(r => r.studentId === open);
    if (i >= 0 && i < rows.length - 1) openLearner(rows[i + 1].studentId); else setOpen(null);
  };

  const num = { ...s.td, textAlign: 'right', fontVariantNumeric: 'tabular-nums' };
  const thr = { ...s.th, textAlign: 'right' };
  const inp = { ...s.input, padding: '8px 10px' };
  const className = rows?.[0]?.gradeLevel == null ? '' : ({ '-2': 'Playgroup', '-1': 'PP1', '0': 'PP2' }[rows[0].gradeLevel] || `Grade ${rows[0].gradeLevel}`);
  const matched = rows?.filter(r => r.matchesExcel).length ?? 0;
  const inExcel = rows?.filter(r => r.excelPaid != null).length ?? 0;

  return (
    <div>
      <div style={{ fontSize: 13, color: t.textMuted, marginBottom: 8 }}>
        <Link to={`/records/fees/${year}?term=${term}&tab=receipts`} style={{ color: t.accent, textDecoration: 'none' }}>Fees {year}</Link> › Term {term} › Receipts
      </div>
      <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'flex-end', gap: 12, flexWrap: 'wrap', marginBottom: 16 }}>
        <h1 style={{ ...s.title, margin: 0 }}>{className} · receipts · Term {term} {year}</h1>
        <div style={{ display: 'flex', alignItems: 'center', gap: 14, flexWrap: 'wrap' }}>
          {rows && <span style={{ color: t.textMuted, fontWeight: 600 }}>{matched} of {inExcel} learners match the Excel</span>}
          <button style={{ ...s.btn, padding: '9px 16px' }} disabled={!rows || printing} onClick={printBook}>
            {printing ? 'Preparing…' : `🖨️ Black book ${year} (Terms 1–3)`}
          </button>
        </div>
      </div>

      <div style={{ ...s.card, padding: 0, overflow: 'hidden' }}>
        <div style={s.tableWrap}>
          <table style={s.table}>
            <thead><tr>
              <th style={s.th}>Adm</th><th style={s.th}>Learner</th><th style={thr}>BBF</th><th style={thr}>Charged</th>
              <th style={thr}>Received</th><th style={thr}>C/d</th><th style={thr}>Excel "paid"</th><th style={s.th}>Receipts vs Excel</th>
            </tr></thead>
            <tbody>
              {!rows ? <tr><td colSpan={8} style={s.empty}>Loading…</td></tr>
                : rows.length === 0 ? <tr><td colSpan={8} style={s.empty}>No learners.</td></tr>
                : rows.map((r, i) => [
                  <tr key={r.studentId} onClick={() => openLearner(r.studentId)}
                      style={{ ...s.rowBg(i), cursor: 'pointer', outline: open === r.studentId ? `2px solid ${t.accent}` : 'none', outlineOffset: -2 }}>
                    <td style={s.td}>{r.admissionNumber}</td>
                    <td style={{ ...s.td, fontWeight: 600 }}>{r.fullName}{r.status !== 'ACTIVE' && <span style={{ color: t.textMuted, fontWeight: 400 }}> · {r.status === 'GRADUATED' ? 'graduated' : 'left'}</span>}</td>
                    <td style={num}>{bal(r.bd)}</td>
                    <td style={num}>{ksh(r.charged)}</td>
                    <td style={num}>{ksh(r.received)}</td>
                    <td style={{ ...num, fontWeight: 700, color: r.cd < 0 ? t.successText : t.text }}>{bal(r.cd)}</td>
                    <td style={{ ...num, color: t.textMuted }}>{ksh(r.excelPaid)}</td>
                    <td style={s.td}><MatchChip row={r} t={t} /></td>
                  </tr>,
                  open === r.studentId && (
                    <tr key={`${r.studentId}-entry`}>
                      <td colSpan={8} style={{ padding: 16, background: t.accentSubtle, borderBottom: `1px solid ${t.border}` }}>
                        {receipts.length > 0 && (
                          <table style={{ ...s.table, fontSize: 13, marginBottom: 12, background: t.surface, borderRadius: 8 }}>
                            <tbody>{receipts.map(x => edit?.receiptId === x.receiptId ? (
                              <tr key={x.receiptId}>
                                <td style={{ ...s.td, padding: '6px 8px' }}><input style={{ ...inp, width: 100 }} value={edit.receiptNo} onChange={e => setEdit({ ...edit, receiptNo: e.target.value })} /></td>
                                <td style={{ ...s.td, padding: '6px 8px' }}><input type="date" style={{ ...inp, width: 150 }} value={edit.date} onChange={e => setEdit({ ...edit, date: e.target.value })} /></td>
                                <td style={{ ...s.td, padding: '6px 8px' }}><input style={{ ...inp, width: 110, textAlign: 'right' }} inputMode="numeric" value={edit.amount} onChange={e => setEdit({ ...edit, amount: e.target.value })} /></td>
                                <td style={{ ...s.td, padding: '6px 8px' }}>
                                  <div style={{ display: 'flex', gap: 6, flexWrap: 'wrap' }}>
                                    <select style={{ ...inp, width: 140 }} value={edit.method || ''} onChange={e => setEdit({ ...edit, method: e.target.value || null })}>
                                      <option value="">—</option>{METHODS.map(([k, n]) => <option key={k} value={k}>{n}</option>)}
                                    </select>
                                    <input style={{ ...inp, width: 130 }} placeholder="M-Pesa code / cheque" value={edit.reference || ''} onChange={e => setEdit({ ...edit, reference: e.target.value })} />
                                    <select style={{ ...inp, width: 100 }} title="Term ticked on the receipt" value={edit.term} onChange={e => setEdit({ ...edit, term: e.target.value })}>
                                      {[1, 2, 3].map(n => <option key={n} value={n}>Term {n}</option>)}
                                    </select>
                                  </div>
                                </td>
                                <td style={{ ...s.td, padding: '6px 8px', textAlign: 'right', whiteSpace: 'nowrap' }}>
                                  <button onClick={saveEdit} style={{ ...s.btn, padding: '5px 12px', fontSize: 12 }}>Save</button>{' '}
                                  <button onClick={() => setEdit(null)} style={{ ...s.btnCancel, padding: '5px 10px', fontSize: 12, color: t.text }}>Cancel</button>
                                </td>
                              </tr>
                            ) : (
                              <tr key={x.receiptId}>
                                <td style={{ ...s.td, padding: '6px 10px', fontWeight: 700 }}>No. {x.receiptNo}</td>
                                <td style={{ ...s.td, padding: '6px 10px' }}>{x.date}</td>
                                <td style={{ ...s.td, padding: '6px 10px', textAlign: 'right' }}>{ksh(x.amount)}</td>
                                <td style={{ ...s.td, padding: '6px 10px', color: t.textMuted }}>{METHOD_NAME[x.method] || '—'}{x.reference ? ` · ${x.reference}` : ''}</td>
                                <td style={{ ...s.td, padding: '6px 10px', textAlign: 'right', whiteSpace: 'nowrap' }}>
                                  <button onClick={() => setEdit({ receiptId: x.receiptId, receiptNo: x.receiptNo, date: x.date, amount: String(x.amount),
                                                                   method: x.method, reference: x.reference || '', term: String(term) })}
                                          style={{ ...s.btnCancel, padding: '3px 10px', fontSize: 12, color: t.text }}>Edit</button>{' '}
                                  <button onClick={() => remove(x)} style={{ ...s.removeBtn, padding: '3px 10px', fontSize: 12 }}>Delete</button>
                                </td>
                              </tr>))}
                            </tbody>
                          </table>
                        )}
                        <form onSubmit={add} style={{ display: 'flex', gap: 8, flexWrap: 'wrap', alignItems: 'flex-end' }}>
                          <label style={s.field}><span style={s.label}>Receipt No.</span>
                            <input ref={noRef} style={{ ...inp, width: 110 }} value={form.receiptNo} inputMode="numeric"
                                   onChange={e => setForm({ ...form, receiptNo: e.target.value })} required /></label>
                          <label style={s.field}><span style={s.label}>Date</span>
                            <input type="date" style={{ ...inp, width: 150 }} value={form.date} onChange={e => setForm({ ...form, date: e.target.value })} required /></label>
                          <label style={s.field}><span style={s.label}>Amount (KSh)</span>
                            <input style={{ ...inp, width: 120 }} value={form.amount} inputMode="numeric"
                                   onChange={e => setForm({ ...form, amount: e.target.value })} required /></label>
                          <label style={s.field}><span style={s.label}>Paid by</span>
                            <select style={{ ...inp, width: 150 }} value={form.method} onChange={e => setForm({ ...form, method: e.target.value })}>
                              {METHODS.map(([k, n]) => <option key={k} value={k}>{n}</option>)}
                            </select></label>
                          <label style={s.field}><span style={s.label}>M-Pesa code / cheque (optional)</span>
                            <input style={{ ...inp, width: 170 }} value={form.reference} onChange={e => setForm({ ...form, reference: e.target.value })} /></label>
                          <button type="submit" style={{ ...s.btn, padding: '9px 18px' }} disabled={saving}>{saving ? 'Saving…' : 'Add ↵'}</button>
                          <button type="button" onClick={next} style={{ ...s.btnCancel, padding: '9px 14px', color: t.text }}>Next learner →</button>
                          <button type="button" onClick={() => setCancelMode(m => !m)} style={{ ...s.resetBtn, padding: '9px 12px' }}>Spoilt receipt…</button>
                        </form>
                        {cancelMode && (
                          <form onSubmit={addCancelled} style={{ display: 'flex', gap: 8, flexWrap: 'wrap', alignItems: 'flex-end', marginTop: 10 }}>
                            <label style={s.field}><span style={s.label}>Spoilt receipt No.</span>
                              <input style={{ ...inp, width: 110 }} value={cancelForm.receiptNo} onChange={e => setCancelForm({ ...cancelForm, receiptNo: e.target.value })} required /></label>
                            <label style={s.field}><span style={s.label}>Why</span>
                              <input style={{ ...inp, width: 220 }} value={cancelForm.cancelReason} onChange={e => setCancelForm({ ...cancelForm, cancelReason: e.target.value })} required /></label>
                            <button type="submit" style={{ ...s.resetBtn, padding: '9px 14px' }}>Record as cancelled</button>
                          </form>
                        )}
                        <div style={{ fontSize: 12.5, color: t.textMuted, marginTop: 8 }}>
                          Type the receipt for the term ticked on it. Date and "paid by" stay filled in for the next receipt.
                        </div>
                      </td>
                    </tr>
                  ),
                ])}
            </tbody>
          </table>
        </div>
      </div>
    </div>
  );
}
