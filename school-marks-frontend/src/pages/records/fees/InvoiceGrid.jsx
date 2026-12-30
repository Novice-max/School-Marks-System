import { useCallback, useEffect, useState } from 'react';
import toast from 'react-hot-toast';
import { getInvoice, setFeeCharge, copyPrevInvoice, setClassItem, setSponsored, getExtraNames } from '../../../api/client';
import ExtrasBox from './ExtrasBox';
import { ksh, INVOICE_ITEMS, errorText } from './feesUi';

/**
 * One class's invoice for a term, like the manager's Excel. Item figures can be typed over;
 * Amount invoiced, Balance due and the TOTAL row recalculate at once. BBF and Amount paid
 * come from the system (last term's balance, receipts typed).
 */
export default function InvoiceGrid({ year, term, classId, className, closed, s, t }) {
  const [rows, setRows] = useState(null);
  const [editing, setEditing] = useState(null);     // `${studentId}:${item}`
  const [draft, setDraft] = useState('');
  const [bulk, setBulk] = useState({ item: 'TUITION', amount: '' });
  const [busy, setBusy] = useState(false);
  const [hover, setHover] = useState(null);
  const [extrasFor, setExtrasFor] = useState(null);   // { row, anchor }
  const [names, setNames] = useState([]);            // extras used this term, for suggestions
  const [newExtra, setNewExtra] = useState('');

  const load = useCallback(() => getInvoice(year, term, classId).then(r => setRows(r.data))
    .catch(async e => toast.error(await errorText(e, 'Could not load the invoice'))), [year, term, classId]);
  useEffect(() => { setRows(null); load(); }, [load]);
  const loadNames = useCallback(() => getExtraNames(year, term).then(r => setNames(r.data)).catch(() => {}), [year, term]);
  useEffect(() => { loadNames(); }, [loadNames]);

  // Columns: the fixed items; every extra is added up in the one Extras column
  const shown = INVOICE_ITEMS;

  // Amount invoiced = BBF + fixed items + all extras
  const total = (r) => r.bd + Object.values(r.items).reduce((a, b) => a + (b || 0), 0) + (r.extrasTotal || 0);

  const save = async (r, item) => {
    const key = `${r.studentId}:${item}`;
    if (editing !== key) return;
    setEditing(null);
    const amount = Math.round(Number(String(draft).replace(/,/g, '')) || 0);
    if (amount === (r.items[item] || 0)) return;
    if (amount < 0) { toast.error('The amount can\'t be negative'); return; }
    // Show it straight away, then save
    setRows(rs => rs.map(x => x.studentId !== r.studentId ? x : { ...x, items: { ...x.items, [item]: amount || undefined } }));
    try {
      await setFeeCharge({ studentId: r.studentId, academicYear: year, term, item, amount });
    } catch (e) {
      toast.error(await errorText(e, 'Could not save'));
      load();
    }
  };

  const run = async (fn, ok) => {
    setBusy(true);
    try { const res = await fn(); toast.success(ok(res.data)); await load(); }
    catch (e) { toast.error(await errorText(e, 'Could not do that')); }
    finally { setBusy(false); }
  };


  // Every cell keeps the same size whether it is shown, hovered or being typed in, so nothing moves:
  // the edit box fills the cell's own text line and its frame is drawn outside it (box-shadow).
  const LINE = 20;
  const cellIn = { display: 'block', width: '100%', height: LINE, lineHeight: `${LINE}px`, boxSizing: 'border-box',
                   textAlign: 'right', padding: '0 4px', margin: 0, border: 0, borderRadius: 4, font: 'inherit',
                   background: t.surface, color: t.text, outline: 'none', boxShadow: `0 0 0 2px ${t.accent}` };
  const num = { ...s.td, textAlign: 'right', fontVariantNumeric: 'tabular-nums', padding: '10px 10px', height: LINE + 20,
                lineHeight: `${LINE}px`, whiteSpace: 'nowrap', boxSizing: 'border-box' };
  const auto = { ...num, color: t.successText };
  const thr = { ...s.th, textAlign: 'right', padding: '10px', whiteSpace: 'normal', lineHeight: 1.2 };

  const tot = (f) => (rows || []).reduce((a, r) => a + f(r), 0);

  return (
    <div>
      {!closed && (
        <div style={{ display: 'flex', gap: 10, flexWrap: 'wrap', alignItems: 'center', marginBottom: 14 }}>
          <button style={{ ...s.btnCancel, color: t.text, padding: '9px 14px' }} disabled={busy}
                  onClick={() => run(() => copyPrevInvoice(year, term, classId), d => d.items ? `${d.items} items copied from last term` : 'Nothing to copy — everyone already has an invoice, or last term is empty')}>
            ⧉ Start from last term's invoice
          </button>
          <span style={{ display: 'inline-flex', gap: 6, alignItems: 'center', border: `1px solid ${t.border}`, borderRadius: 10, padding: '4px 6px' }}>
            <select style={{ ...s.select, padding: '6px 8px', minWidth: 0 }} value={bulk.item} onChange={e => setBulk({ ...bulk, item: e.target.value })}>
              {INVOICE_ITEMS.map(([k, n]) => <option key={k} value={k}>{n}</option>)}
              <optgroup label="Extras">
                {names.map(n => <option key={n} value={`EXTRA:${n}`}>Extra: {n}</option>)}
                <option value="EXTRA:">Extra: new name…</option>
              </optgroup>
            </select>
            {bulk.item === 'EXTRA:' && (
              <input style={{ ...s.input, width: 150, padding: '6px 8px' }} placeholder="Name of extra" maxLength={40}
                     value={newExtra} onChange={e => setNewExtra(e.target.value)} />
            )}
            <input style={{ ...s.input, width: 100, padding: '6px 8px' }} placeholder="Amount" inputMode="numeric" value={bulk.amount}
                   onChange={e => setBulk({ ...bulk, amount: e.target.value })} />
            <button style={{ ...s.btn, padding: '7px 12px' }} disabled={busy || !bulk.amount || (bulk.item === 'EXTRA:' && !newExtra.trim())}
                    onClick={() => run(() => setClassItem(year, term, classId, bulk.item === 'EXTRA:' ? { ...bulk, item: `EXTRA:${newExtra.trim()}` } : bulk),
                                       d => { loadNames(); return bulk.item.startsWith('EXTRA:') ? `Set for ${d.learners} learners, sponsored included (left learners skipped)` : `Set for ${d.learners} learners (sponsored and left learners skipped)`; })}>
              Set for whole class
            </button>
          </span>
        </div>
      )}
      {closed && <p style={{ color: t.textMuted }}>🔒 This term is closed — the invoice can't change.</p>}

      <div style={{ ...s.card, padding: 0, overflow: 'hidden' }}>
        <div style={s.tableWrap}>
          <table style={{ ...s.table, fontSize: 13.5 }}>
            <thead><tr>
              <th style={s.th}>#</th><th style={s.th}>Adm</th><th style={s.th}>Name</th><th style={thr}>BBF</th>
              {shown.map(([k, n]) => <th key={k} style={thr}>{n}</th>)}
              <th style={thr}>Extras</th>
              <th style={thr}>Amount invoiced</th><th style={thr}>Amount paid</th><th style={thr}>Balance due</th>
            </tr></thead>
            <tbody>
              {!rows ? <tr><td colSpan={8 + shown.length} style={s.empty}>Loading…</td></tr>
                : rows.length === 0 ? <tr><td colSpan={8 + shown.length} style={s.empty}>No learners in this class.</td></tr>
                : rows.map((r, i) => {
                  const inv = total(r), bal = inv - r.received;
                  return (
                    <tr key={r.studentId} style={s.rowBg(i)} onMouseEnter={() => setHover(r.studentId)} onMouseLeave={() => setHover(null)}>
                      <td style={{ ...s.td, color: t.textMuted }}>{i + 1}</td>
                      <td style={s.td}>{r.admissionNumber}</td>
                      <td style={{ ...s.td, fontWeight: 600, minWidth: 260, whiteSpace: 'nowrap', lineHeight: `${LINE}px`, height: LINE + 20, boxSizing: 'border-box' }}>
                        {r.fullName}
                        {r.status !== 'ACTIVE' && <span style={{ color: t.textMuted, fontWeight: 400 }}> · {r.status === 'GRADUATED' ? 'graduated' : 'left'}</span>}
                        {' '}
                        {(r.sponsored || !closed) && <button title={closed ? '' : r.sponsored ? 'Remove the Sponsored tag' : 'Mark as sponsored (fees paid by a sponsor)'} disabled={closed}
                                onClick={() => run(() => setSponsored(r.studentId, !r.sponsored), d => d.sponsored ? `${r.fullName} marked as sponsored` : 'Sponsored tag removed')}
                                style={{ visibility: r.sponsored || hover === r.studentId ? 'visible' : 'hidden', verticalAlign: 'middle', lineHeight: '14px',
                                         border: 0, cursor: closed ? 'default' : 'pointer', borderRadius: 999, fontSize: 10.5, fontWeight: 800, padding: '2px 8px',
                                         background: r.sponsored ? '#3b2f63' : 'transparent', color: r.sponsored ? '#c4b5fd' : t.textFaint,
                                         outline: r.sponsored ? 'none' : `1px dashed ${t.border}` }}>
                          {r.sponsored ? 'SPONSORED' : '+ sponsored'}
                        </button>}
                      </td>
                      <td style={{ ...auto, color: r.bd < 0 ? t.successText : t.textMuted }}>{r.bd ? ksh(r.bd) : ''}</td>
                      {shown.map(([k]) => {
                        const key = `${r.studentId}:${k}`;
                        const v = r.items[k] || 0;
                        return (
                          <td key={k} style={{ ...num, cursor: closed ? 'default' : 'text', minWidth: 96, width: 96 }}
                              onClick={() => { if (!closed && editing !== key) { setEditing(key); setDraft(v ? String(v) : ''); } }}>
                            {editing === key
                              ? <input ref={el => { if (el && document.activeElement !== el) { el.focus({ preventScroll: true }); el.select(); } }} style={cellIn} value={draft} inputMode="numeric"
                                       onChange={e => setDraft(e.target.value)} onBlur={() => save(r, k)}
                                       onKeyDown={e => { if (e.key === 'Enter') e.currentTarget.blur(); if (e.key === 'Escape') setEditing(null); }} />
                              : v ? ksh(v) : <span style={{ color: t.textFaint }}>–</span>}
                          </td>
                        );
                      })}
                      <td style={{ ...num, cursor: closed ? 'default' : 'pointer', minWidth: 96, width: 96 }}
                          title={(r.extras || []).map(e => `${e.name}: ${ksh(e.amount)}`).join('\n') || (closed ? '' : 'Add an extra')}
                          onClick={e => { if (!closed) setExtrasFor({ row: r, anchor: e.currentTarget.getBoundingClientRect() }); }}>
                        {r.extrasTotal
                          ? <><span style={{ borderBottom: `1px dashed ${t.accent}` }}>{ksh(r.extrasTotal)}</span>
                              <sup style={{ color: t.textMuted, fontSize: 10, marginLeft: 3 }}>{r.extras.length}</sup></>
                          : <span style={{ color: t.textFaint }}>{closed ? '–' : '+'}</span>}
                      </td>
                      <td style={{ ...auto, fontWeight: 800 }}>{ksh(inv)}</td>
                      <td style={auto}>{ksh(r.received)}</td>
                      <td style={{ ...auto, fontWeight: 800, color: bal > 0 ? t.warningText : t.successText }}>{bal < 0 ? `Cr ${ksh(-bal)}` : ksh(bal)}</td>
                    </tr>
                  );
                })}
              {rows && rows.length > 0 && (
                <tr style={{ background: t.accentSubtle }}>
                  <td colSpan={3} style={{ ...s.td, fontWeight: 800 }}>TOTAL</td>
                  <td style={{ ...num, fontWeight: 800 }}>{ksh(tot(r => r.bd))}</td>
                  {shown.map(([k]) => <td key={k} style={{ ...num, fontWeight: 800 }}>{ksh(tot(r => r.items[k] || 0))}</td>)}
                  <td style={{ ...num, fontWeight: 800 }}>{ksh(tot(r => r.extrasTotal || 0))}</td>
                  <td style={{ ...num, fontWeight: 800 }}>{ksh(tot(total))}</td>
                  <td style={{ ...num, fontWeight: 800 }}>{ksh(tot(r => r.received))}</td>
                  <td style={{ ...num, fontWeight: 800 }}>{ksh(tot(r => total(r) - r.received))}</td>
                </tr>
              )}
            </tbody>
          </table>
        </div>
      </div>
      {extrasFor && (
        <ExtrasBox row={extrasFor.row} anchor={extrasFor.anchor} year={year} term={term} className={className} names={names} s={s} t={t}
                   onClose={() => setExtrasFor(null)} onSaved={() => { setExtrasFor(null); load(); loadNames(); }} />
      )}
      <p style={{ fontSize: 12.5, color: t.textMuted }}>
        Click a figure to change it; Enter saves. Click <b>Extras</b> to list a learner's extras (Saturday classes, swimming, trips…) — each one is added to Amount invoiced and prints by name on the invoice. <span style={{ color: t.successText }}>Green figures are worked out by the system</span>:
        BBF is last term's balance, Amount paid is the receipts typed. Every change is recorded in the activity log.
      </p>
    </div>
  );
}
