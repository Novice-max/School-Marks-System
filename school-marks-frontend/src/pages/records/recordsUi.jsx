// Small shared pieces for the school office pages.

export const classLabel = (c) => !c ? '—' :
  c.gradeLevel === -2 ? 'Playgroup' :
  c.gradeLevel === -1 ? 'PP1' :
  c.gradeLevel === 0  ? 'PP2' : `Grade ${c.gradeLevel}`;

export const statusOf = (st) => st.status === 'GRADUATED' ? 'Graduated'
  : st.status === 'LEFT' ? 'Left' : st.status === 'ACTIVE' ? 'Active' : (st.status || 'Active');

export const ageOf = (dob) => {
  if (!dob) return null;
  const d = new Date(dob), n = new Date();
  let a = n.getFullYear() - d.getFullYear();
  if (n.getMonth() < d.getMonth() || (n.getMonth() === d.getMonth() && n.getDate() < d.getDate())) a--;
  return a;
};

export const fmtDate = (iso) => !iso ? null
  : new Date(iso + (iso.length === 10 ? 'T00:00:00' : '')).toLocaleDateString('en-GB', { day: 'numeric', month: 'short', year: 'numeric' });

export const initials = (first = '', last = '') =>
  `${first.trim()[0] || ''}${last.trim()[0] || ''}`.toUpperCase();

export const todayNairobi = () => new Date().toLocaleDateString('en-CA', { timeZone: 'Africa/Nairobi' });

export function StatusPill({ status, t }) {
  const label = typeof status === 'string' ? status : statusOf(status);
  const look = label === 'Active' ? { background: t.successBg, color: t.successText }
             : label === 'Graduated' ? { background: t.infoBg, color: t.infoText }
             : { background: t.dangerBg, color: t.danger };
  return <span style={{ ...look, padding: '3px 10px', borderRadius: 999, fontSize: 12, fontWeight: 700 }}>{label}</span>;
}

/** A plain list of learners; click a row to open their file. */
export function LearnerList({ students, onOpen, s, t, extra }) {
  if (!students.length) return null;
  return (
    <div style={s.tableWrap}>
      <table style={s.table}>
        <thead><tr>{['#', 'Learner', 'Adm No.', 'Class', 'Status', ...(extra ? [extra.title] : [])].map(h => <th key={h} style={s.th}>{h}</th>)}</tr></thead>
        <tbody>
          {students.map((st, i) => (
            <tr key={st.studentId} style={{ ...s.rowBg(i), cursor: 'pointer' }} onClick={() => onOpen(st.studentId)}>
              <td style={{ ...s.td, width: 40, color: t.textFaint }}>{i + 1}</td>
              <td style={{ ...s.td, fontWeight: 600 }}>{st.fullName}</td>
              <td style={s.td}>{st.admissionNumber}</td>
              <td style={s.td}>{st.className}{st.academicYear ? ` · ${st.academicYear}` : ''}</td>
              <td style={s.td}><StatusPill status={st.status} t={t} /></td>
              {extra && <td style={{ ...s.td, color: t.textMuted, fontSize: 13 }}>{extra.render(st)}</td>}
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}
