import { useCallback, useEffect, useState } from 'react';
import toast from 'react-hot-toast';
import { getPrintInvoices, printInvoicesPdf } from '../../../api/client';
import { ksh, deliver, errorText } from './feesUi';

/**
 * Learners' invoices, one A4 page each, laid out like the school's invoice. An invoice gets its
 * number the first time it is printed and keeps it. The date: whatever is chosen here goes on every
 * invoice printed now (reprints included); with no date chosen, new invoices get today's date and
 * reprints keep the date they already have.
 */
export default function PrintInvoices({ year, term, classes, classId, setClassId, s, t }) {
  const [rows, setRows] = useState(null);
  const [ticked, setTicked] = useState([]);
  const [date, setDate] = useState('');   // '' = keep each invoice's saved date (today for new ones)
  const [busy, setBusy] = useState('');

  const load = useCallback(() => {
    if (!classId) return;
    setRows(null);
    getPrintInvoices(year, term, classId).then(r => setRows(r.data))
      .catch(async e => { setRows([]); toast.error(await errorText(e, 'Could not load the invoices')); });
  }, [year, term, classId]);
  useEffect(() => { setTicked([]); load(); }, [load]);

  const cls = classes.find(c => String(c.classId) === String(classId));
  const printable = (rows || []).filter(r => r.total !== 0 || r.thisTerm !== 0);
  const bulk = (rows || []).filter(r => r.inBulk);

  const print = async (key, body, name) => {
    setBusy(key);
    try {
      deliver((await printInvoicesPdf(year, term, { date: date || null, ...body })).data, name, 'application/pdf');
      load();
    } catch (e) { toast.error(await errorText(e, 'Could not make the invoices')); }
    finally { setBusy(''); }
  };

  const toggle = (id) => setTicked(x => x.includes(id) ? x.filter(y => y !== id) : [...x, id]);
  const allTicked = printable.length > 0 && printable.every(r => ticked.includes(r.studentId));
  const tickedInOrder = (rows || []).filter(r => ticked.includes(r.studentId)).map(r => r.studentId);

  const num = { ...s.td, textAlign: 'right', fontVariantNumeric: 'tabular-nums', whiteSpace: 'nowrap' };
  const thr = { ...s.th, textAlign: 'right' };
  const small = { border: `1px solid ${t.accent}`, color: t.accent, background: 'transparent', borderRadius: 8,
                  padding: '5px 12px', fontWeight: 700, cursor: 'pointer', font: 'inherit', fontSize: 13 };

  return (
    <div>
      <div style={{ display: 'flex', gap: 10, alignItems: 'center', flexWrap: 'wrap', marginBottom: 12 }}>
        <select style={{ ...s.select, minWidth: 160 }} value={classId} onChange={e => setClassId(e.target.value)}>
          {classes.map(c => <option key={c.classId} value={c.classId}>{c.name}</option>)}
        </select>
        <label style={{ color: t.textMuted, fontSize: 14, display: 'inline-flex', gap: 8, alignItems: 'center' }}>
          Invoice date
          <input type="date" style={{ ...s.input, width: 160, borderColor: date ? t.accent : undefined }} value={date} onChange={e => setDate(e.target.value)} />
          {date
            ? <button type="button" onClick={() => setDate('')} title="Stop using this date"
                      style={{ border: 0, background: 'transparent', color: t.textMuted, cursor: 'pointer', font: 'inherit', fontSize: 13 }}>✕ clear</button>
            : <span style={{ fontSize: 12, color: t.textFaint }}>not set: reprints keep their date</span>}
        </label>
        <span style={{ flex: 1 }} />
        <button style={{ ...s.btnCancel, color: t.text, padding: '10px 16px' }} disabled={!!busy || ticked.length === 0}
                onClick={() => print('ticked', { studentIds: tickedInOrder }, `Invoices ${cls?.name || ''} Term ${term} ${year}.pdf`)}>
          {busy === 'ticked' ? 'Preparing…' : `🖨️ Print ticked (${ticked.length})`}
        </button>
        <button style={{ ...s.btn, padding: '10px 16px' }} disabled={!!busy || bulk.length === 0}
                onClick={() => print('class', { classId }, `Invoices ${cls?.name || ''} Term ${term} ${year}.pdf`)}>
          {busy === 'class' ? 'Preparing…' : `🖨️ Print whole class (${bulk.length})`}
        </button>
        <button style={{ ...s.btnCancel, color: t.text, padding: '10px 16px' }} disabled={!!busy}
                onClick={() => print('school', {}, `Invoices whole school Term ${term} ${year}.pdf`)}>
          {busy === 'school' ? 'Preparing…' : '🏫 Print whole school'}
        </button>
      </div>
      <p style={{ color: t.textMuted, fontSize: 13, marginTop: 0 }}>
        One A4 page per learner. The invoice number is given the first time an invoice is printed and never changes.
        {date ? <> Every invoice you print now will be dated <b style={{ color: t.text }}>{date.split('-').reverse().join('/')}</b>, reprints included.</>
              : ' Pick an invoice date to put that date on every invoice you print (reprints included); leave it empty to keep each invoice\'s date (today for new ones).'}
        Class and school prints leave out learners with nothing to pay and learners who have left.
      </p>

      <div style={{ ...s.card, padding: 0, overflow: 'hidden' }}>
        <div style={s.tableWrap}>
          <table style={{ ...s.table, fontSize: 14 }}>
            <thead><tr>
              <th style={{ ...s.th, width: 36 }}>
                <input type="checkbox" checked={allTicked} disabled={printable.length === 0}
                       onChange={() => setTicked(allTicked ? [] : printable.map(r => r.studentId))} />
              </th>
              <th style={s.th}>Inv no</th><th style={s.th}>Adm</th><th style={s.th}>Name</th>
              <th style={thr}>Balance b/f</th><th style={thr}>This term</th><th style={thr}>Invoice total</th><th style={s.th}></th>
            </tr></thead>
            <tbody>
              {!rows ? <tr><td colSpan={8} style={s.empty}>Loading…</td></tr>
                : rows.length === 0 ? <tr><td colSpan={8} style={s.empty}>No learners in this class.</td></tr>
                : rows.map((r, i) => {
                  const can = r.total !== 0 || r.thisTerm !== 0;
                  const dim = !can ? { color: t.textFaint } : {};
                  return (
                    <tr key={r.studentId} style={s.rowBg(i)}>
                      <td style={s.td}><input type="checkbox" disabled={!can} checked={ticked.includes(r.studentId)} onChange={() => toggle(r.studentId)} /></td>
                      <td style={{ ...s.td, ...dim, whiteSpace: 'nowrap' }}>
                        {r.invoiceNo ?? <span style={{ color: t.textFaint }}>–</span>}
                        {r.invoiceDate && <span style={{ color: t.textMuted, fontSize: 12 }}> · {r.invoiceDate.split('-').reverse().join('/')}</span>}
                      </td>
                      <td style={{ ...s.td, ...dim }}>{r.admissionNumber}</td>
                      <td style={{ ...s.td, fontWeight: 600, whiteSpace: 'nowrap', ...dim }}>
                        {r.fullName}
                        {r.status !== 'ACTIVE' && <span style={{ color: t.textMuted, fontWeight: 400 }}> · {r.status === 'GRADUATED' ? 'graduated' : 'left'}</span>}
                        {r.sponsored && <span style={{ marginLeft: 8, fontSize: 10.5, fontWeight: 800, padding: '2px 8px', borderRadius: 999, background: '#3b2f63', color: '#c4b5fd' }}>SPONSORED</span>}
                      </td>
                      <td style={{ ...num, color: r.bd > 0 ? t.warningText : r.bd < 0 ? t.successText : t.textMuted }}>
                        {r.bd < 0 ? `(${ksh(-r.bd)}) overpaid` : ksh(r.bd)}
                      </td>
                      <td style={{ ...num, ...dim }}>{ksh(r.thisTerm)}</td>
                      <td style={{ ...num, fontWeight: 800, color: can ? t.successText : t.textFaint }}>{r.total < 0 ? `(${ksh(-r.total)})` : ksh(r.total)}</td>
                      <td style={{ ...s.td, textAlign: 'right', whiteSpace: 'nowrap' }}>
                        {can
                          ? <button style={small} disabled={!!busy}
                                    onClick={() => print(`one${r.studentId}`, { studentIds: [r.studentId] }, `Invoice ${r.admissionNumber} ${r.fullName} Term ${term} ${year}.pdf`)}>
                              {busy === `one${r.studentId}` ? '…' : 'Print'}
                            </button>
                          : <span style={{ color: t.textFaint, fontSize: 13 }}>nothing to pay</span>}
                      </td>
                    </tr>
                  );
                })}
            </tbody>
          </table>
        </div>
      </div>
    </div>
  );
}
