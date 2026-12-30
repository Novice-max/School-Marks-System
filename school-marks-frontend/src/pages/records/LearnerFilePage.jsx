import { useEffect, useState, useCallback } from 'react';
import { useNavigate, useParams, useSearchParams, Link } from 'react-router-dom';
import toast from 'react-hot-toast';
import { usePageStyles } from '../../styles/pageStyles';
import { useAuth } from '../../context/AuthContext';
import { getStudentProfile, getLatestMarks, updateStudent, markStudentLeft, reactivateStudent, getLearnerExams, getLearnerExamMarks } from '../../api/client';
import { canWriteRecords, isSecretary, isSuperAdmin } from '../../utils/roles';
import GuardiansSection from '../../components/records/GuardiansSection';
import TransferLetterDialog from '../../components/records/TransferLetterDialog';
import FeeBook from '../../components/records/FeeBook';
import { classLabel, ageOf, fmtDate, initials, StatusPill } from './recordsUi';

const OUTCOME = { IN_PROGRESS: 'Current', PROMOTED: 'Promoted', REPEATED: 'Repeated', GRADUATED: 'Graduated', LEFT: 'Left' };

// Fields shown on the Details tab and edited in place. need(st) = does this learner need it yet?
const FIELDS = [
  { key: 'firstName',              label: 'First name(s)',          required: true },
  { key: 'lastName',               label: 'Last name',              required: true },
  { key: 'admissionNumber',        label: 'Admission No.',          required: true },
  { key: 'gender',                 label: 'Gender',                 type: 'gender' },
  { key: 'dateOfBirth',            label: 'Date of birth',          type: 'date', need: () => true },
  { key: 'birthCertificateNumber', label: 'Birth certificate No.',  need: () => true },
  { key: 'kemisUli',               label: 'KEMIS No. (ULI)',        need: st => st.classRoom?.gradeLevel >= 1, note: 'from Grade 1' },
  { key: 'assessmentNumber',       label: 'Assessment No.',         need: st => st.classRoom?.gradeLevel >= 3, note: 'from Grade 3' },
  { key: 'admissionDate',          label: 'Admission date',         type: 'date' },
  { key: 'admissionGradeLevel',    label: 'Class joined in',        type: 'grade' },
  { key: 'previousSchool',         label: 'Previous school' },
];

const GENDER = { M: 'Male', F: 'Female' };   // older records use M / F
const GRADES = [[-2, 'Playgroup'], [-1, 'PP1'], [0, 'PP2'], ...[1, 2, 3, 4, 5, 6, 7, 8, 9].map(g => [g, `Grade ${g}`])];
const GRADE_NAME = Object.fromEntries(GRADES);
const editFrom = (st) => ({
  ...Object.fromEntries(FIELDS.map(f => [f.key, st[f.key] ?? ''])),
  gender: GENDER[st.gender] || st.gender || '',
});

/** The learner's file: everything the office keeps about one child, on one page. */
export default function LearnerFilePage() {
  const s = usePageStyles();
  const t = s.tokens;
  const { id } = useParams();
  const [params, setParams] = useSearchParams();
  const navigate = useNavigate();
  const { user } = useAuth();
  const canWrite = canWriteRecords(user);
  const seesFees = isSecretary(user) || isSuperAdmin(user);

  const [profile, setProfile] = useState(null);
  const [marks, setMarks] = useState(null);
  const [tab, setTab] = useState(params.get('new') ? 'guardians' : 'details');
  const [editing, setEditing] = useState(false);
  const [edit, setEdit] = useState(null);
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState('');
  const [exams, setExams] = useState(null);        // exams this learner has marks in
  const [examId, setExamId] = useState('');
  const [examMarks, setExamMarks] = useState(null);
  const [letterOpen, setLetterOpen] = useState(false);
  const closeLetter = useCallback(() => setLetterOpen(false), []);

  const load = useCallback(() =>
    getStudentProfile(id).then(r => { setProfile(r.data); setEdit(editFrom(r.data.student)); })
      .catch(e => setError(e.response?.status === 404 ? 'Learner not found.' : 'Could not load this learner.')), [id]);

  useEffect(() => {
    setProfile(null); setError(''); setEditing(Boolean(params.get('edit')) && canWrite);
    load();
    getLatestMarks(id).then(r => setMarks(r.data)).catch(() => setMarks(null));
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [id, load]);

  // Marks tab: list the learner's exams once, then load the chosen one
  useEffect(() => {
    if (tab !== 'marks' || exams !== null) return;
    getLearnerExams(id).then(r => { setExams(r.data); if (r.data.length) setExamId(String(r.data[0].examId)); })
      .catch(() => setExams([]));
  }, [tab, id, exams]);
  useEffect(() => {
    if (!examId) { setExamMarks(null); return; }
    setExamMarks(null);
    getLearnerExamMarks(id, examId).then(r => setExamMarks(r.data)).catch(() => toast.error('Could not load the marks'));
  }, [id, examId]);

  if (error) return <div style={s.card}><p style={{ ...s.empty, color: t.danger }}>{error}</p></div>;
  if (!profile) return <p style={s.empty}>Loading…</p>;

  const st = profile.student;
  const age = ageOf(st.dateOfBirth);
  const needed = FIELDS.filter(f => f.need && f.need(st));
  const filled = needed.filter(f => st[f.key]).length + (profile.guardians.length ? 1 : 0);
  const total = needed.length + 1;

  const save = async () => {
    setSaving(true);
    try {
      const { admissionNumber, ...rest } = edit;
      await updateStudent(st.studentId, isSuperAdmin(user) ? edit : rest);
      toast.success('Record saved');
      setEditing(false);
      if (params.get('edit')) setParams({}, { replace: true });
      load();
    } catch (err) { toast.error(err.response?.data?.message || 'Could not save'); }
    finally { setSaving(false); }
  };

  const toggleLeft = async () => {
    const leaving = st.status === 'ACTIVE';
    if (!window.confirm(leaving
      ? `Mark ${st.firstName} ${st.lastName} as LEFT the school today?\n\nTheir marks and records are kept.`
      : `Reactivate ${st.firstName} ${st.lastName}? (Only for a leaving recorded by mistake this year.)`)) return;
    try {
      if (leaving) await markStudentLeft(st.studentId); else await reactivateStudent(st.studentId);
      toast.success(leaving ? 'Marked as left' : 'Reactivated');
      load();
    } catch (err) { toast.error(err.response?.data?.message || 'Could not update'); }
  };

  const card = { ...s.card, borderRadius: 16, padding: 20, marginBottom: 16 };
  const row = (label, value, missing, note) => (
    <div key={label} style={{ display: 'flex', justifyContent: 'space-between', gap: 12, padding: '10px 0', borderTop: `1px solid ${t.border}`, fontSize: 14 }}>
      <span style={{ color: t.textMuted }}>{label}</span>
      {value ? <b style={{ color: t.text, textAlign: 'right' }}>{value}</b>
        : missing ? <b style={{ color: t.warningText, fontWeight: 600 }}>Missing{note ? ` (${note})` : ''}</b>
        : <span style={{ color: t.textFaint }}>—</span>}
    </div>
  );
  const show = (f) => f.type === 'date' ? fmtDate(st[f.key]) : f.type === 'grade' ? GRADE_NAME[st[f.key]] : st[f.key];

  const tabBtn = (key, label, disabled) => (
    <button key={key} disabled={disabled} onClick={() => setTab(key)}
      style={{ padding: '10px 14px', border: 0, background: 'transparent', font: 'inherit', fontWeight: 600, cursor: disabled ? 'default' : 'pointer',
               color: disabled ? t.textFaint : tab === key ? t.accent : t.textMuted,
               borderBottom: tab === key ? `3px solid ${t.accent}` : '3px solid transparent', marginBottom: -1 }}>
      {label}
    </button>
  );

  const guardiansBox = (
    <GuardiansSection studentId={st.studentId} studentName={st.firstName} guardians={profile.guardians}
      canWrite={canWrite} onChanged={load} />
  );

  return (
    <div>
      <div style={{ fontSize: 13, color: t.textMuted, marginBottom: 10 }}>
        <Link to="/records" style={{ color: t.accent, textDecoration: 'none' }}>Front desk</Link>
        {' › '}
        <Link to={`/records/lists?type=register&class=${st.classRoom?.classId}`} style={{ color: t.accent, textDecoration: 'none' }}>
          {classLabel(st.classRoom)} · {st.classRoom?.academicYear}
        </Link>
        {' › '}<b style={{ color: t.text }}>{st.firstName} {st.lastName}</b>
      </div>

      {/* Header */}
      <div style={{ ...card, display: 'flex', gap: 18, alignItems: 'center', flexWrap: 'wrap' }}>
        <div style={{ width: 72, height: 72, borderRadius: 18, background: t.accent, color: '#fff', display: 'grid', placeItems: 'center',
                      fontSize: 26, fontWeight: 800, flexShrink: 0 }}>{initials(st.firstName, st.lastName)}</div>
        <div style={{ flex: 1, minWidth: 220 }}>
          <div style={{ display: 'flex', gap: 10, alignItems: 'center', flexWrap: 'wrap' }}>
            <h1 style={{ margin: 0, fontSize: 22, color: t.text }}>{st.firstName} {st.lastName}</h1>
            <StatusPill status={profile.statusLabel} t={t} />
          </div>
          <div style={{ display: 'flex', gap: 16, color: t.textMuted, fontSize: 13, marginTop: 6, flexWrap: 'wrap' }}>
            <span>Adm <b style={{ color: t.text }}>{st.admissionNumber}</b></span>
            <span>{classLabel(st.classRoom)} · {st.classRoom?.academicYear}</span>
            <span>{GENDER[st.gender] || st.gender || '—'}{age != null ? ` · ${age} yrs` : ''}</span>
            {st.admissionDate && <span>Admitted {fmtDate(st.admissionDate)}</span>}
            <span>Records {filled} of {total}</span>
          </div>
        </div>
        {canWrite && !editing && (
          <button style={s.btn} onClick={() => { setTab('details'); setEditing(true); }}>✏️ Edit</button>
        )}
      </div>

      {params.get('new') && profile.guardians.length === 0 && (
        <div style={{ ...card, background: t.infoBg, color: t.infoText, borderColor: t.infoBorder, padding: 14 }}>
          ✅ Admitted. Now add the parent the school should call first.
        </div>
      )}

      {/* Tabs */}
      <div style={{ display: 'flex', gap: 4, borderBottom: `1px solid ${t.border}`, marginBottom: 16, flexWrap: 'wrap', alignItems: 'center' }}>
        {tabBtn('details', 'Details')}
        {tabBtn('guardians', `Guardians (${profile.guardians.length})`)}
        {tabBtn('history', 'Class history')}
        {tabBtn('marks', 'Marks')}
        {tabBtn('documents', 'Documents · soon', true)}
        {seesFees && tabBtn('fees', 'Fees')}
        {canWrite && st.status !== 'ACTIVE' && (
          <button onClick={() => setLetterOpen(true)} style={{ marginLeft: 'auto', border: 0, background: 'transparent', font: 'inherit', fontWeight: 600,
                   cursor: 'pointer', color: t.accent, padding: '10px 6px' }}>📄 Transfer letter</button>
        )}
        {canWrite && st.status !== 'GRADUATED' && (
          <button onClick={toggleLeft} style={{ marginLeft: st.status === 'ACTIVE' ? 'auto' : 0, border: 0, background: 'transparent', font: 'inherit', fontWeight: 600,
                   cursor: 'pointer', color: st.status === 'ACTIVE' ? t.danger : t.accent, padding: '10px 6px' }}>
            {st.status === 'ACTIVE' ? '🚪 Mark as left' : '↩️ Reactivate'}
          </button>
        )}
      </div>

      {letterOpen && <TransferLetterDialog studentId={st.studentId} s={s} t={t} onClose={closeLetter} onPrinted={load} />}

      {tab === 'details' && (
        <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(340px, 1fr))', gap: 16, alignItems: 'start' }}>
          <div style={card}>
            <b style={{ fontSize: 15, color: t.text }}>Learner details</b>
            {!editing ? (
              <div style={{ marginTop: 8 }}>
                {FIELDS.filter(f => !['firstName', 'lastName', 'admissionNumber', 'gender'].includes(f.key))
                  .map(f => row(f.label, show(f), f.need && f.need(st), f.note))}
                {st.parentContact && row('Parent contact (old field)', st.parentContact)}
              </div>
            ) : (
              <div style={{ display: 'flex', flexDirection: 'column', gap: 12, marginTop: 12 }}>
                {FIELDS.map(f => (
                  <div key={f.key} style={s.field}>
                    <label style={s.label}>{f.label}{f.required ? ' *' : ''}</label>
                    {f.key === 'admissionNumber' && !isSuperAdmin(user) ? (
                      <div style={{ ...s.input, display: 'flex', alignItems: 'center', gap: 8, opacity: 0.85, cursor: 'not-allowed', boxSizing: 'border-box' }}
                           title="Only the super admin can change an admission number">
                        <span aria-hidden>🔒</span><b>{st.admissionNumber}</b>
                      </div>
                    ) : f.type === 'grade' ? (
                      <select style={s.input} value={edit[f.key] ?? ''} onChange={e => setEdit({ ...edit, [f.key]: e.target.value })}>
                        <option value="">— not recorded —</option>
                        {GRADES.filter(([g]) => g <= (st.classRoom?.gradeLevel ?? 9)).map(([g, n]) => <option key={g} value={g}>{n}</option>)}
                      </select>
                    ) : f.type === 'gender' ? (
                      <select style={s.input} value={edit.gender || ''} onChange={e => setEdit({ ...edit, gender: e.target.value })}>
                        <option value="">—</option><option>Male</option><option>Female</option>
                      </select>
                    ) : (
                      <input style={{ ...s.input, borderColor: f.need && f.need(st) && !edit[f.key] ? t.warningBorder : undefined }}
                        type={f.type === 'date' ? 'date' : 'text'} value={edit[f.key] || ''}
                        onChange={e => setEdit({ ...edit, [f.key]: e.target.value })} />
                    )}
                  </div>
                ))}
                <div style={{ display: 'flex', gap: 8 }}>
                  <button style={s.btn} onClick={save} disabled={saving}>{saving ? 'Saving…' : '💾 Save'}</button>
                  <button style={s.btnCancel} onClick={() => { setEditing(false); setEdit(editFrom(st)); }}>Cancel</button>
                </div>
              </div>
            )}
          </div>
          <div>
            {guardiansBox}
            <div style={card}>
              <b style={{ fontSize: 15, color: t.text }}>Latest exam · read-only</b>
              {!marks || !marks.marks?.length
                ? <div style={{ fontSize: 13, color: t.textFaint, marginTop: 8 }}>{marks?.examName === 'No exams' ? 'No exams in this class yet.' : 'No marks yet.'}</div>
                : <div style={{ display: 'flex', justifyContent: 'space-between', padding: '10px 0', borderTop: `1px solid ${t.border}`, marginTop: 8, fontSize: 14 }}>
                    <span style={{ color: t.textMuted }}>{marks.examName}</span><b style={{ color: t.text }}>Average {marks.average}% · {marks.grade}</b>
                  </div>}
              <div style={{ fontSize: 12, color: t.textFaint, marginTop: 6 }}>Marks are entered by teachers. The office can view and print only.</div>
            </div>
          </div>
        </div>
      )}

      {tab === 'guardians' && <div style={{ maxWidth: 720 }}>{guardiansBox}</div>}

      {tab === 'history' && (
        <div style={{ ...card, maxWidth: 720 }}>
          <b style={{ fontSize: 15, color: t.text }}>Class history</b>
          {profile.enrollments.map((e, i) => (
            <div key={i} style={{ display: 'flex', justifyContent: 'space-between', gap: 8, padding: '10px 0', borderTop: `1px solid ${t.border}`, fontSize: 14 }}>
              <span style={{ color: t.text }}>{e.academicYear} · {e.className}</span>
              <span style={{ color: e.outcome === 'LEFT' ? t.danger : t.textMuted }}>
                {OUTCOME[e.outcome] || e.outcome}{e.startDate ? ` · from ${fmtDate(e.startDate)}` : ''}{e.endDate ? ` to ${fmtDate(e.endDate)}` : ''}
              </span>
            </div>
          ))}
        </div>
      )}

      {tab === 'fees' && seesFees && (
        <div style={{ ...card, maxWidth: 900 }}><FeeBook studentId={st.studentId} s={s} t={t} /></div>
      )}

      {tab === 'marks' && (
        <div style={{ ...card, maxWidth: 760 }}>
          <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: 12, flexWrap: 'wrap' }}>
            <b style={{ fontSize: 15, color: t.text }}>Marks · read-only</b>
            {exams?.length > 0 && (
              <select style={{ ...s.input, minWidth: 280 }} value={examId} onChange={e => setExamId(e.target.value)}>
                {exams.map(e => <option key={e.examId} value={e.examId}>{e.label} · {e.className.replace(' (JSS)', '')}</option>)}
              </select>
            )}
          </div>
          {exams === null ? <p style={s.empty}>Loading…</p>
            : exams.length === 0 ? <p style={s.empty}>No marks recorded for this learner yet.</p>
            : !examMarks ? <p style={s.empty}>Loading…</p>
            : (
              <div style={{ ...s.tableWrap, marginTop: 14 }}>
                <table style={s.table}>
                  <thead><tr>{['Subject', 'Score', 'Grade'].map(h => <th key={h} style={s.th}>{h}</th>)}</tr></thead>
                  <tbody>
                    {examMarks.marks.map((m, i) => (
                      <tr key={m.subject} style={s.rowBg(i)}><td style={s.td}>{m.subject}</td><td style={s.td}>{m.score}</td><td style={s.td}>{m.grade}</td></tr>
                    ))}
                    <tr><td style={{ ...s.td, fontWeight: 700 }}>Average ({examMarks.marks.length} subjects)</td>
                      <td style={{ ...s.td, fontWeight: 700 }}>{examMarks.average}</td><td style={{ ...s.td, fontWeight: 700 }}>{examMarks.grade}</td></tr>
                  </tbody>
                </table>
              </div>
            )}
          <div style={{ fontSize: 12, color: t.textFaint, marginTop: 10 }}>
            Marks are entered by teachers. Full report cards and marklists: <button onClick={() => navigate('/records/reports')} style={{ border: 0, background: 'none', color: t.accent, cursor: 'pointer', font: 'inherit', padding: 0 }}>Report cards & marklists →</button>
          </div>
        </div>
      )}
    </div>
  );
}
