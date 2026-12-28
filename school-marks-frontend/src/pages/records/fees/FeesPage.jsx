import { useEffect, useState } from 'react';
import { Navigate, useNavigate, useParams, useSearchParams } from 'react-router-dom';
import toast from 'react-hot-toast';
import { usePageStyles } from '../../../styles/pageStyles';
import { getFeeTerm, getFeeYears, getFeeClasses, getInvoicePdf, getInvoiceXlsx, getBlackBookPdf } from '../../../api/client';
import { ksh, bal, deliver, errorText } from './feesUi';
import InvoiceGrid from './InvoiceGrid';
import ImportDialog from './ImportDialog';
import PrintInvoices from './PrintInvoices';
import ExportButton from '../../../components/ExportButton';

const TABS = [['summary', 'Summary'], ['invoices', 'Invoices'], ['receipts', 'Receipts'], ['book', 'Black book (whole year)'], ['print', 'Print invoices']];

/** /records/fees → the latest school year that has started (2026 first) */
export function FeesHome() {
  const [to, setTo] = useState(null);
  useEffect(() => {
    getFeeYears().then(r => {
      const now = String(new Date().getFullYear());
      const ys = r.data;
      setTo(ys.includes(now) ? now : ys[0] || '2026');
    }).catch(() => setTo('2026'));
  }, []);
  return to ? <Navigate to={`/records/fees/${to}`} replace /> : null;
}

/** One school year of fees: term pills, then Summary / Invoices / Receipts / Black book. */
export default function FeesPage() {
  const s = usePageStyles();
  const t = s.tokens;
  const navigate = useNavigate();
  const { year } = useParams();
  const [params, setParams] = useSearchParams();
  const term = Number(params.get('term') || 1);
  const tab = params.get('tab') || 'summary';
  const [data, setData] = useState(null);
  const [error, setError] = useState('');
  const [classes, setClasses] = useState([]);
  const [classId, setClassId] = useState(params.get('class') || '');
  const [importing, setImporting] = useState(false);
  const [busy, setBusy] = useState('');
  const [reload, setReload] = useState(0);

  useEffect(() => {
    setData(null); setError('');
    getFeeTerm(year, term).then(r => setData(r.data)).catch(async e => setError(await errorText(e, 'Could not load fees')));
  }, [year, term, reload]);
  useEffect(() => {
    getFeeClasses(year).then(r => {
      setClasses(r.data);
      setClassId(c => c && r.data.some(x => String(x.classId) === String(c)) ? c : (r.data[0] ? String(r.data[0].classId) : ''));
    }).catch(() => setClasses([]));
  }, [year]);

  const go = (changes) => setParams({ term: String(term), tab, ...changes }, { replace: true });
  const num = { ...s.td, textAlign: 'right', fontVariantNumeric: 'tabular-nums' };
  const thr = { ...s.th, textAlign: 'right' };
  const rn = data?.receiptNumbers;
  const closed = !!data?.closed;
  const cls = classes.find(c => String(c.classId) === String(classId));

  const get = async (key, fn, name, type) => {
    setBusy(key);
    try { deliver((await fn()).data, name, type); }
    catch (e) { toast.error(await errorText(e, 'Could not make the file')); }
    finally { setBusy(''); }
  };
  const PDF = 'application/pdf';
  const XLSX = 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet';

  // Export menu: whole school on Summary; this class first, then whole school, on Invoices
  const schoolGroup = {
    title: `Invoice & payments · Term ${term} ${year} · whole school`,
    options: [
      { format: 'xlsx', label: 'Excel', note: "One sheet per class, with formulas, like the manager's file",
        run: () => get('xlsx', () => getInvoiceXlsx(year, term), `INVOICE TERM ${term} ${year}.xlsx`, XLSX) },
      { format: 'pdf', label: 'PDF', note: 'Ready to print · each class on its own page',
        run: () => get('pdf', () => getInvoicePdf(year, term), `Invoice Term ${term} ${year} whole school.pdf`, PDF) },
    ],
  };
  const classGroup = cls && {
    title: `${cls.name} · Term ${term} ${year}`,
    options: [
      { format: 'xlsx', label: 'Excel', note: 'This class only, with formulas',
        run: () => get('xlsx', () => getInvoiceXlsx(year, term, cls.classId), `INVOICE TERM ${term} ${year} ${cls.name.toUpperCase()}.xlsx`, XLSX) },
      { format: 'pdf', label: 'PDF', note: 'This class only, ready to print',
        run: () => get('pdf', () => getInvoicePdf(year, term, cls.classId), `Invoice ${cls.name} Term ${term} ${year}.pdf`, PDF) },
    ],
  };
  const exportGroups = tab === 'invoices' && classGroup ? [classGroup, schoolGroup] : [schoolGroup];

  return (
    <div>
      <div style={{ fontSize: 13, color: t.textMuted, marginBottom: 6 }}>Fees · black book › <b style={{ color: t.text }}>{year}</b></div>
      <h1 style={{ ...s.title, marginBottom: 6 }}>Fees {year}</h1>
      <p style={{ color: t.textMuted, marginTop: 0, marginBottom: 14, fontSize: 14 }}>
        BBF + invoiced − received = balance c/d (carried to the next term as its BBF). "Cr" means the learner is in credit (paid ahead).
      </p>

      <div style={{ display: 'flex', gap: 10, flexWrap: 'wrap', marginBottom: 10, alignItems: 'center' }}>
        {[1, 2, 3].map(tm => (
          <button key={tm} onClick={() => go({ term: String(tm) })}
            style={{ padding: '9px 18px', borderRadius: 999, fontWeight: 700, cursor: 'pointer', fontSize: 14,
                     border: `1.5px solid ${tm === term ? t.accent : t.border}`, background: tm === term ? t.accent : t.surface,
                     color: tm === term ? '#fff' : t.text }}>Term {tm}</button>
        ))}
        {closed && <span style={{ color: t.textMuted, fontWeight: 600 }}>🔒 Closed</span>}
        {(tab === 'summary' || tab === 'invoices') && <ExportButton busy={!!busy} t={t} groups={exportGroups} />}
      </div>

      <div style={{ display: 'flex', gap: 4, borderBottom: `1px solid ${t.border}`, marginBottom: 18, flexWrap: 'wrap' }}>
        {TABS.map(([k, n]) => (
          <button key={k} onClick={() => go({ tab: k })}
            style={{ border: 0, background: 'transparent', padding: '10px 16px', cursor: 'pointer', font: 'inherit', fontWeight: 650,
                     color: tab === k ? t.accent : t.textMuted, borderBottom: `2.5px solid ${tab === k ? t.accent : 'transparent'}`, marginBottom: -1 }}>{n}</button>
        ))}
      </div>

      {error && <div style={s.card}><p style={{ ...s.empty, color: t.danger }}>{error}</p></div>}

      {/* ── Summary ── */}
      {tab === 'summary' && !error && (!data ? <div style={s.card}><p style={s.empty}>Loading…</p></div> : (
        <>
          <div style={{ ...s.card, padding: 0, overflow: 'hidden' }}>
            <div style={s.tableWrap}>
              <table style={s.table}>
                <thead><tr>
                  <th style={s.th}>Class</th><th style={thr}>Learners</th><th style={thr}>BBF</th>
                  <th style={thr}>Invoiced</th><th style={thr}>Received</th><th style={thr}>Balance c/d</th>
                  <th style={thr}>Excel "paid"</th><th style={thr}>Receipts ≠ Excel</th>
                </tr></thead>
                <tbody>
                  {data.classes.length === 0 && <tr><td colSpan={8} style={s.empty}>No invoices or learners for this term yet.</td></tr>}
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

          <p style={{ color: t.textMuted, fontSize: 13, marginTop: 4, marginBottom: 18 }}>
            <b>Export</b> (top right) gives the invoice &amp; payments laid out like the manager's invoice Excel, one class per sheet or page. Amount paid = receipts typed up to now, so it can be printed at any stage.
            <b> Receipts ≠ Excel</b> counts learners whose typed receipts don't yet add up to the Excel's AMOUNT PAID.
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
      ))}

      {/* ── Invoices ── */}
      {tab === 'invoices' && (
        <>
          <div style={{ display: 'flex', gap: 10, alignItems: 'center', flexWrap: 'wrap', marginBottom: 14 }}>
            <select style={{ ...s.select, minWidth: 160 }} value={classId} onChange={e => { setClassId(e.target.value); go({ class: e.target.value }); }}>
              {classes.map(c => <option key={c.classId} value={c.classId}>{c.name}</option>)}
            </select>
            {!closed && <button style={{ ...s.btnCancel, color: t.text, padding: '9px 14px' }} onClick={() => setImporting(true)}>⬆️ Import invoice Excel (whole school)</button>}
          </div>
          {cls && <InvoiceGrid key={`${year}-${term}-${classId}-${reload}`} year={year} term={term} classId={classId} className={cls.name} closed={closed} s={s} t={t} />}
          {importing && <ImportDialog year={year} term={term} s={s} t={t} onClose={() => setImporting(false)} onDone={() => setReload(x => x + 1)} />}
        </>
      )}

      {/* ── Receipts ── */}
      {tab === 'receipts' && (
        <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fill, minmax(200px, 1fr))', gap: 12 }}>
          {classes.map(c => {
            const sum = data?.classes.find(x => String(x.classId) === String(c.classId));
            return (
              <button key={c.classId} onClick={() => navigate(`/records/fees/${year}/${term}/class/${c.classId}`)}
                style={{ ...s.card, marginBottom: 0, textAlign: 'left', cursor: 'pointer', border: `1px solid ${t.border}`, font: 'inherit' }}>
                <div style={{ fontWeight: 800, color: t.accent, fontSize: 16 }}>{c.name}</div>
                <div style={{ color: t.textMuted, fontSize: 13, marginTop: 4 }}>
                  {sum ? <>Received {ksh(sum.received)} · {sum.mismatches ? `${sum.mismatches} to match` : '✓ all match'}</> : 'No invoice yet'}
                </div>
              </button>
            );
          })}
        </div>
      )}

      {/* ── Print invoices ── */}
      {tab === 'print' && classId && (
        <PrintInvoices year={year} term={term} classes={classes} classId={classId}
                       setClassId={c => { setClassId(c); go({ class: c }); }} s={s} t={t} />
      )}

      {/* ── Black book ── */}
      {tab === 'book' && (
        <div style={{ ...s.card }}>
          <p style={{ color: t.textMuted, marginTop: 0 }}>One account per learner with Terms 1, 2 and 3 of {year}: money received on the left, fees invoiced on the right, each term balanced.</p>
          <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fill, minmax(230px, 1fr))', gap: 10 }}>
            {classes.map(c => (
              <button key={c.classId} disabled={!!busy} style={{ ...s.btnCancel, color: t.text, padding: '12px 14px', textAlign: 'left' }}
                      onClick={() => get(`bb${c.classId}`, () => getBlackBookPdf(year, c.classId), `Black book ${c.name} ${year}.pdf`, PDF)}>
                {busy === `bb${c.classId}` ? 'Preparing…' : `🖨️ ${c.name} · ${year}`}
              </button>
            ))}
          </div>
        </div>
      )}
    </div>
  );
}
