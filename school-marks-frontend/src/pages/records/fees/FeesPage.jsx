import { useEffect, useState } from 'react';
import { useNavigate, useSearchParams } from 'react-router-dom';
import { usePageStyles } from '../../../styles/pageStyles';
import { getFeeTerm } from '../../../api/client';
import { ksh, bal, YEARS } from './feesUi';

/** Fees overview for one term: totals per class, and checks on the receipt numbers. */
export default function FeesPage() {
  const s = usePageStyles();
  const t = s.tokens;
  const navigate = useNavigate();
  const [params, setParams] = useSearchParams();
  const year = params.get('year') || '2026';
  const term = Number(params.get('term') || 1);
  const [data, setData] = useState(null);
  const [error, setError] = useState('');

  useEffect(() => {
    setData(null); setError('');
    getFeeTerm(year, term).then(r => setData(r.data)).catch(e => setError(e.response?.data?.message || 'Could not load fees'));
  }, [year, term]);

  const pick = (y, tm) => setParams({ year: y, term: String(tm) }, { replace: true });
  const num = { ...s.td, textAlign: 'right', fontVariantNumeric: 'tabular-nums' };
  const thr = { ...s.th, textAlign: 'right' };
  const rn = data?.receiptNumbers;

  return (
    <div>
      <h1 style={{ ...s.title, marginBottom: 6 }}>Fees · black book</h1>
      <p style={{ color: t.textMuted, marginTop: 0, marginBottom: 18, fontSize: 14 }}>
        BBF + charges − receipts = balance c/d (carried to next term as its BBF). "Cr" means the learner is in credit (paid ahead).
      </p>

      <div style={{ display: 'flex', gap: 10, flexWrap: 'wrap', marginBottom: 18, alignItems: 'center' }}>
        <select style={{ ...s.select, minWidth: 110 }} value={year} onChange={e => pick(e.target.value, term)}>
          {YEARS.map(y => <option key={y}>{y}</option>)}
        </select>
        {[1, 2, 3].map(tm => (
          <button key={tm} onClick={() => pick(year, tm)}
            style={{ padding: '9px 18px', borderRadius: 999, fontWeight: 700, cursor: 'pointer', fontSize: 14,
                     border: `1.5px solid ${tm === term ? t.accent : t.border}`, background: tm === term ? t.accent : t.surface,
                     color: tm === term ? '#fff' : t.text }}>Term {tm}</button>
        ))}
        {data?.closed && <span style={{ color: t.textMuted, fontWeight: 600 }}>🔒 Closed</span>}
      </div>

      {error ? <div style={s.card}><p style={{ ...s.empty, color: t.danger }}>{error}</p></div>
        : !data ? <div style={s.card}><p style={s.empty}>Loading…</p></div>
        : (
          <>
            <div style={{ ...s.card, padding: 0, overflow: 'hidden' }}>
              <div style={s.tableWrap}>
                <table style={s.table}>
                  <thead><tr>
                    <th style={s.th}>Class</th><th style={thr}>Learners</th><th style={thr}>BBF</th>
                    <th style={thr}>Charged</th><th style={thr}>Received</th><th style={thr}>Balance c/d</th>
                    <th style={thr}>Excel "paid"</th><th style={thr}>Receipts ≠ Excel</th>
                  </tr></thead>
                  <tbody>
                    {data.classes.length === 0 && <tr><td colSpan={8} style={s.empty}>No charges or learners for this term yet.</td></tr>}
                    {data.classes.map((c, i) => (
                      <tr key={c.classId ?? 'none'} style={{ ...s.rowBg(i), cursor: c.classId ? 'pointer' : 'default' }}
                          onClick={() => c.classId && navigate(`/records/fees/${year}/${term}/class/${c.classId}`)}>
                        <td style={{ ...s.td, fontWeight: 700, color: t.accent }}>{c.name}</td>
                        <td style={num}>{c.learners}</td>
                        <td style={num}>{bal(c.bd)}</td>
                        <td style={num}>{ksh(c.charged)}</td>
                        <td style={num}>{ksh(c.received)}</td>
                        <td style={{ ...num, fontWeight: 700 }}>{bal(c.cd)}</td>
                        <td style={{ ...num, color: t.textMuted }}>{ksh(c.excelPaid)}</td>
                        <td style={{ ...num, color: c.mismatches ? t.warningText : t.successText, fontWeight: 700 }}>{c.mismatches || '✓'}</td>
                      </tr>
                    ))}
                    <tr style={{ background: t.accentSubtle }}>
                      <td style={{ ...s.td, fontWeight: 800 }}>Whole school</td>
                      {['learners', 'bd', 'charged', 'received', 'cd', 'excelPaid', 'mismatches'].map(k => (
                        <td key={k} style={{ ...num, fontWeight: 800 }}>{k === 'bd' || k === 'cd' ? bal(data.total[k]) : ksh(data.total[k])}</td>
                      ))}
                    </tr>
                  </tbody>
                </table>
              </div>
            </div>

            <p style={{ color: t.textMuted, fontSize: 13, marginTop: -8, marginBottom: 20 }}>
              <b>Receipts ≠ Excel</b> counts the learners whose typed receipts don't yet add up to the Excel's AMOUNT PAID.
              It goes down to ✓ as receipts are typed; whatever is left at the end is the list for the manager to explain.
            </p>

            <div style={s.card}>
              <h3 style={s.cardTitle}>Receipt numbers · Term {term} {year}</h3>
              {rn.count === 0 ? <p style={{ color: t.textMuted, margin: 0 }}>No receipts entered yet.</p> : (
                <div style={{ display: 'grid', gap: 8, fontSize: 14, color: t.text }}>
                  <div>{rn.count} receipts entered, numbers {rn.lowest} – {rn.highest}.</div>
                  <div>{rn.gaps.length === 0 ? <span style={{ color: t.successText }}>✓ No gaps in the numbering.</span>
                    : <><b style={{ color: t.warningText }}>Missing numbers:</b> {rn.gaps.join(', ')} <span style={{ color: t.textMuted }}>(not entered yet, or a spoilt receipt to record as cancelled)</span></>}</div>
                  {rn.cancelled.length > 0 && <div style={{ color: t.textMuted }}>Cancelled: {rn.cancelled.join(', ')}</div>}
                </div>
              )}
            </div>
          </>
        )}
    </div>
  );
}
