import { useEffect, useMemo, useState } from 'react';
import { useSearchParams } from 'react-router-dom';
import toast from 'react-hot-toast';
import { usePageStyles } from '../../styles/pageStyles';
import { getClassLists, getMovement, getOfficeSummary, printOfficeList } from '../../api/client';
import { fmtDate } from './recordsUi';

const TYPES = [
  { key: 'register',  icon: '🗒️', title: 'Class register',          sub: 'Names with attendance boxes, one page per class' },
  { key: 'admission', icon: '🔢', title: 'Admission numbers list',   sub: 'Every learner in school, by class' },
  { key: 'movement',  icon: '🔁', title: 'Learner movement',         sub: 'Roll by class, newcomers and transfers, by term or year' },
];
// Term of a school year from today's date (December before the year starts = Term 1)
const currentTerm = (year) => {
  const d = new Date(), y = Number(year);
  if (d < new Date(y, 4, 1)) return 1;
  return d < new Date(y, 8, 1) ? 2 : 3;
};
const shortClass = (n) => (n || '').replace(' (JSS)', '');
const periodLabel = (term, year) => (Number(term) === 0 ? `School year ${year}` : `Term ${term} · ${year}`);

/** Printed lists for the school office: registers, admission numbers, newcomers and transfers. */
export default function RegistersPage() {
  const s = usePageStyles();
  const t = s.tokens;
  const [params] = useSearchParams();
  const [type, setType] = useState(params.get('type') || 'register');
  const [year, setYear] = useState('');
  const [term, setTerm] = useState(1);
  const [classId, setClassId] = useState(params.get('class') || 'all');
  const [classes, setClasses] = useState(null);
  const [movement, setMovement] = useState(null);

  useEffect(() => {
    getOfficeSummary().then(r => { setYear(r.data.academicYear); setTerm(currentTerm(r.data.academicYear)); }).catch(() => {});
    getClassLists().then(r => setClasses(r.data)).catch(() => toast.error('Could not load the classes'));
  }, []);

  useEffect(() => {
    if (type !== 'movement' || !year) return;
    setMovement(null);
    getMovement(year, term).then(r => setMovement(r.data)).catch(e => toast.error(e.response?.data?.message || 'Could not load'));
  }, [type, year, term]);

  const chosen = useMemo(() => (classes || []).filter(c => classId === 'all' || String(c.classId) === String(classId)), [classes, classId]);
  const total = chosen.reduce((n, c) => n + c.learners.length, 0);

  const [busy, setBusy] = useState(false);
  const pdfName = () => type === 'register' ? `Class register Term ${term} ${year}`
    : type === 'admission' ? `Admission numbers Term ${term} ${year}`
    : `Learner movement ${Number(term) === 0 ? year : `Term ${term} ${year}`}`;

  /** Gets the PDF from the server; open = show it in a new tab (print from there), otherwise download it. */
  const getPdf = async (open) => {
    setBusy(true);
    try {
      const params = type === 'movement' ? { year, term } : { term, ...(classId !== 'all' ? { classId } : {}) };
      const res = await printOfficeList(type, params);
      const url = URL.createObjectURL(new Blob([res.data], { type: 'application/pdf' }));
      // Open in a new tab (same way as report cards); if the browser blocks it, download instead
      if (!open || !window.open(url, '_blank')) {
        if (open) toast('Pop-up blocked, so the PDF was downloaded instead');
        const a = document.createElement('a');
        a.href = url; a.download = `${pdfName()}.pdf`;
        document.body.appendChild(a); a.click(); a.remove();
      }
      setTimeout(() => URL.revokeObjectURL(url), 60000);
    } catch (e) {
      let msg = 'Could not make the PDF';
      try { msg = JSON.parse(await e.response.data.text()).message || msg; } catch { /* keep default */ }
      toast.error(msg);
    } finally {
      setBusy(false);
    }
  };

  const card = { ...s.card, borderRadius: 16, padding: 20 };
  const termSelect = (allowYear) => (
    <div style={s.field}>
      <label style={s.label}>Period</label>
      <select style={s.input} value={term} onChange={e => setTerm(Number(e.target.value))}>
        {[1, 2, 3].map(n => <option key={n} value={n}>Term {n} · {year}</option>)}
        {allowYear && <option value={0}>Whole school year {year}</option>}
      </select>
    </div>
  );
  const ready = type === 'movement' ? Boolean(movement) : Boolean(classes);

  return (
    <div>
      <h1 style={s.title}>Registers & lists</h1>

      <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(230px, 1fr))', gap: 14, marginBottom: 16 }}>
        {TYPES.map(x => (
          <button key={x.key} onClick={() => { setType(x.key); if (x.key !== 'movement' && term === 0) setTerm(currentTerm(year)); }}
            style={{ ...card, marginBottom: 0, display: 'flex', gap: 14, alignItems: 'center', cursor: 'pointer', textAlign: 'left',
                     font: 'inherit', color: t.text, border: `2px solid ${type === x.key ? t.accent : t.border}` }}>
            <span style={{ width: 44, height: 44, borderRadius: 12, background: t.accentSubtle, display: 'grid', placeItems: 'center', fontSize: 21, flexShrink: 0 }}>{x.icon}</span>
            <span><b style={{ display: 'block', fontSize: 15 }}>{x.title}</b><span style={{ color: t.textMuted, fontSize: 12 }}>{x.sub}</span></span>
          </button>
        ))}
      </div>

      <div style={card}>
        <div style={{ display: 'flex', gap: 14, flexWrap: 'wrap', alignItems: 'flex-end', marginBottom: 16 }}>
          {type !== 'movement' && (
            <div style={s.field}>
              <label style={s.label}>Class</label>
              <select style={s.input} value={classId} onChange={e => setClassId(e.target.value)}>
                <option value="all">All classes</option>
                {(classes || []).map(c => <option key={c.classId} value={c.classId}>{shortClass(c.name)}</option>)}
              </select>
            </div>
          )}
          {termSelect(type === 'movement')}
          <button style={{ ...s.btn, padding: '10px 20px' }} disabled={!ready || busy} onClick={() => getPdf(true)}>
            {busy ? 'Preparing…' : '🖨️ Open PDF to print'}
          </button>
          <button style={{ ...s.btnCancel, padding: '10px 20px', color: t.text }} disabled={!ready || busy} onClick={() => getPdf(false)}>⬇️ Download PDF</button>
        </div>

        {/* On-screen preview */}
        {!ready ? <p style={s.empty}>Loading…</p> : type === 'movement' ? (
          <>
            <h3 style={s.cardTitle}>Newcomers · {movement.newcomers.length}</h3>
            <Preview s={s} t={t} rows={movement.newcomers} cols={[['admissionNumber', 'Adm'], ['fullName', 'Name'], ['className', 'Class'], ['date', 'Joined'], ['previousSchool', 'Previous school']]} />
            <h3 style={{ ...s.cardTitle, marginTop: 16 }}>Transfers out / left · {movement.leavers.length}</h3>
            <Preview s={s} t={t} rows={movement.leavers} cols={[['admissionNumber', 'Adm'], ['fullName', 'Name'], ['className', 'Class'], ['date', 'Left']]} />
          </>
        ) : (
          <>
            <div style={{ fontSize: 13, color: t.textMuted, marginBottom: 10 }}>
              {chosen.length} class{chosen.length === 1 ? '' : 'es'} · {total} learners · {periodLabel(term, year)}
              {type === 'register' ? ' · each class prints on its own page' : ''}
            </div>
            {chosen.map(c => (
              <div key={c.classId} style={{ marginBottom: 14 }}>
                <b style={{ color: t.text }}>{shortClass(c.name)}</b>
                <span style={{ color: t.textFaint, fontSize: 13 }}> · {c.learners.length} learners{c.classTeacher ? ` · ${c.classTeacher}` : ''}</span>
              </div>
            ))}
          </>
        )}
      </div>
    </div>
  );
}

function Preview({ rows, cols, s, t }) {
  if (!rows.length) return <p style={{ color: t.textFaint, fontSize: 13 }}>None.</p>;
  return (
    <div style={s.tableWrap}>
      <table style={s.table}>
        <thead><tr><th style={s.th}>#</th>{cols.map(([, h]) => <th key={h} style={s.th}>{h}</th>)}</tr></thead>
        <tbody>{rows.map((r, i) => (
          <tr key={r.studentId} style={s.rowBg(i)}>
            <td style={s.td}>{i + 1}</td>
            {cols.map(([k]) => <td key={k} style={s.td}>{k === 'date' ? (fmtDate(r[k]) || '—') : (r[k] || '')}</td>)}
          </tr>))}
        </tbody>
      </table>
    </div>
  );
}
