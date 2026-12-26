import { useEffect, useMemo, useState } from 'react';
import { useSearchParams } from 'react-router-dom';
import toast from 'react-hot-toast';
import { usePageStyles } from '../../styles/pageStyles';
import { getClassLists, getMovement, getOfficeSummary } from '../../api/client';
import { fmtDate } from './recordsUi';

const TYPES = [
  { key: 'register',  icon: '🗒️', title: 'Class register',          sub: 'Names with attendance boxes, one page per class' },
  { key: 'admission', icon: '🔢', title: 'Admission numbers list',   sub: 'Every learner in school, by class' },
  { key: 'movement',  icon: '🔁', title: 'Newcomers & transfers',    sub: 'Who joined and who left, by term or year' },
];
const DAYS = ['M', 'T', 'W', 'T', 'F', 'M', 'T', 'W', 'T', 'F'];
const SCHOOL = 'SANTA ANA CALM WATERS ACADEMY & J.S.S';
const ADDRESS = 'P.O. Box 65039-00618 Ruaraka · 0722 479 793 · calmwaters91@gmail.com';

// Term of a school year from today's date (December before the year starts = Term 1)
const currentTerm = (year) => {
  const d = new Date(), y = Number(year);
  if (d < new Date(y, 4, 1)) return 1;
  return d < new Date(y, 8, 1) ? 2 : 3;
};
const esc = (v) => String(v ?? '').replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
const shortClass = (n) => (n || '').replace(' (JSS)', '');
const periodLabel = (term, year) => (Number(term) === 0 ? `School year ${year}` : `Term ${term} · ${year}`);

/** Opens a print-ready copy in a new tab and starts printing (or Save as PDF). */
function printDocument(title, body) {
  const w = window.open('', '_blank');
  if (!w) { toast.error('Allow pop-ups for this site to print'); return; }
  w.document.write(`<!doctype html><html><head><meta charset="utf-8"><title>${esc(title)}</title><style>
    @page { size: A4; margin: 14mm 12mm; }
    body { font-family: Arial, Helvetica, sans-serif; color: #111; font-size: 11pt; margin: 0; }
    .head { display: flex; align-items: center; gap: 14px; border-bottom: 2px solid #111; padding-bottom: 8px; margin-bottom: 10px; }
    .head img { width: 58px; height: 58px; object-fit: contain; }
    .head h1 { font-size: 15pt; margin: 0; } .head p { margin: 2px 0 0; font-size: 9pt; color: #333; }
    h2 { font-size: 13pt; margin: 10px 0 2px; } .meta { font-size: 10pt; margin-bottom: 8px; color: #222; }
    table { width: 100%; border-collapse: collapse; margin-bottom: 10px; }
    th, td { border: 1px solid #555; padding: 4px 6px; font-size: 10pt; text-align: left; }
    th { background: #eee; } td.box, th.box { width: 22px; text-align: center; padding: 4px 0; }
    td.n { width: 28px; color: #555; } .page { page-break-after: always; } .page:last-child { page-break-after: auto; }
    .foot { font-size: 8.5pt; color: #555; margin-top: 6px; display: flex; justify-content: space-between; }
    .sign { margin-top: 18px; font-size: 10pt; } .none { font-style: italic; color: #555; }
  </style></head><body>${body}
  <script>window.onload = () => setTimeout(() => window.print(), 300);<\/script></body></html>`);
  w.document.close();
}

const header = (title) => `<div class="head"><img src="${window.location.origin}/school_logo.png" alt="">
  <div><h1>${SCHOOL}</h1><p>${ADDRESS}</p><p><b>${esc(title)}</b></p></div></div>`;
const footer = () => `<div class="foot"><span>Printed ${new Date().toLocaleDateString('en-GB', { day: 'numeric', month: 'long', year: 'numeric' })}</span><span>Santa Ana school system</span></div>`;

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

  const print = () => {
    const period = periodLabel(term, year);
    if (type === 'register') {
      const pages = chosen.map(c => `<div class="page">${header('CLASS REGISTER')}
        <h2>${esc(shortClass(c.name))} — ${esc(period)}</h2>
        <div class="meta">Class teacher: ${esc(c.classTeacher || '____________________')} &nbsp;·&nbsp; Learners: ${c.learners.length}
          &nbsp;·&nbsp; Weeks: ______ to ______</div>
        <table><tr><th class="n">#</th><th style="width:60px">Adm</th><th>Name</th><th style="width:34px">Sex</th>${DAYS.map(d => `<th class="box">${d}</th>`).join('')}</tr>
        ${c.learners.map((l, i) => `<tr><td class="n">${i + 1}</td><td>${esc(l.admission_number)}</td>
          <td>${esc(l.first_name)} ${esc(l.last_name)}</td><td>${esc((l.gender || '').charAt(0))}</td>${DAYS.map(() => '<td class="box"></td>').join('')}</tr>`).join('')}
        </table><div class="sign">Class teacher's signature: ____________________</div>${footer()}</div>`);
      printDocument(`Class register ${period}`, pages.join(''));
    } else if (type === 'admission') {
      const body = header(`ADMISSION NUMBERS — ${period}`) + chosen.map(c => `
        <h2>${esc(shortClass(c.name))} <span style="font-weight:normal;font-size:10pt">(${c.learners.length} learners)</span></h2>
        <table><tr><th class="n">#</th><th style="width:70px">Adm No.</th><th>Name</th><th style="width:60px">Gender</th></tr>
        ${c.learners.map((l, i) => `<tr><td class="n">${i + 1}</td><td>${esc(l.admission_number)}</td><td>${esc(l.first_name)} ${esc(l.last_name)}</td><td>${esc(l.gender || '')}</td></tr>`).join('')}
        </table>`).join('') + `<p><b>Total learners: ${total}</b></p>${footer()}`;
      printDocument(`Admission numbers ${period}`, body);
    } else if (movement) {
      const table = (rows, dateLabel, extraHead, extra) => rows.length === 0 ? '<p class="none">None.</p>' :
        `<table><tr><th class="n">#</th><th>Adm No.</th><th>Name</th><th>Class</th><th>${dateLabel}</th>${extraHead ? `<th>${extraHead}</th>` : ''}</tr>
        ${rows.map((r, i) => `<tr><td class="n">${i + 1}</td><td>${esc(r.admissionNumber)}</td><td>${esc(r.fullName)}</td><td>${esc(r.className)}</td>
          <td>${esc(fmtDate(r.date) || '—')}</td>${extra ? `<td>${esc(extra(r))}</td>` : ''}</tr>`).join('')}</table>`;
      const body = header(`NEWCOMERS & TRANSFERS — ${period}`) +
        `<h2>Newcomers (${movement.newcomers.length})</h2>${table(movement.newcomers, 'Joined', 'Previous school', r => r.previousSchool || '')}` +
        `<h2>Transfers out / left (${movement.leavers.length})</h2>${table(movement.leavers, 'Left')}` +
        `<p><b>Net change: ${movement.newcomers.length - movement.leavers.length >= 0 ? '+' : ''}${movement.newcomers.length - movement.leavers.length}</b></p>${footer()}`;
      printDocument(`Newcomers and transfers ${period}`, body);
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
          <button style={{ ...s.btn, padding: '10px 20px' }} disabled={!ready} onClick={print}>🖨️ Print</button>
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
                <div style={{ fontSize: 13, color: t.textMuted, marginTop: 4 }}>
                  {c.learners.slice(0, 6).map(l => `${l.admission_number} ${l.first_name} ${l.last_name}`).join(' · ')}{c.learners.length > 6 ? ' …' : ''}
                </div>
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
