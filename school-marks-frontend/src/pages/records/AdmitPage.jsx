import { useEffect, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import toast from 'react-hot-toast';
import { usePageStyles } from '../../styles/pageStyles';
import { useAuth } from '../../context/AuthContext';
import { getClasses, getAcademicYears, getNextAdmissionNumber, admitStudent } from '../../api/client';
import { canWriteRecords } from '../../utils/roles';
import { classLabel, todayNairobi } from './recordsUi';

const EMPTY = {
  firstName: '', lastName: '', gender: 'Male', dateOfBirth: '', admissionDate: '',
  birthCertificateNumber: '', kemisUli: '', assessmentNumber: '', previousSchool: '',
};

export default function AdmitPage() {
  const s = usePageStyles();
  const t = s.tokens;
  const { user } = useAuth();
  const navigate = useNavigate();
  const [classes, setClasses] = useState([]);
  const [classId, setClassId] = useState('');
  const [form, setForm] = useState(EMPTY);
  const [next, setNext] = useState('');
  const [saving, setSaving] = useState(false);

  useEffect(() => {
    Promise.all([getClasses(), getAcademicYears()]).then(([c, y]) => {
      const current = (y.data || []).find(a => a.isCurrent)?.academicYear;
      setClasses((c.data || []).filter(x => !current || x.academicYear === current)
        .sort((a, b) => a.gradeLevel - b.gradeLevel));
    }).catch(() => toast.error('Could not load classes'));
    getNextAdmissionNumber().then(r => setNext(r.data.admissionNumber)).catch(() => {});
  }, []);

  if (!canWriteRecords(user)) return <p style={s.empty}>Only the office and admins can admit learners.</p>;

  const submit = async (e, confirmDuplicate = false) => {
    e?.preventDefault();
    if (!classId) { toast.error('Choose the class'); return; }
    setSaving(true);
    try {
      const { data } = await admitStudent({ ...form, classId: Number(classId), confirmDuplicate,
        admissionDate: form.admissionDate || todayNairobi() });
      toast.success(`${data.firstName} ${data.lastName} admitted · No. ${data.admissionNumber}`);
      navigate(`/records/learner/${data.studentId}?new=1`);
    } catch (err) {
      const dup = err.response?.status === 409 ? err.response.data?.duplicates : null;
      if (dup?.length) {
        const list = dup.map(d => `• ${d.fullName}, No. ${d.admissionNumber}, ${d.className || '—'}, born ${d.dateOfBirth || 'unknown'} (${d.status})`).join('\n');
        if (window.confirm(`A learner with this name is already on record:\n\n${list}\n\nIs this a different child? OK = admit anyway.`)) {
          setSaving(false);
          return submit(null, true);
        }
      } else toast.error(err.response?.data?.message || 'Could not admit the learner');
    } finally { setSaving(false); }
  };

  const field = (key, label, type = 'text', extra = {}) => (
    <div style={s.field}>
      <label style={s.label}>{label}</label>
      <input style={s.input} type={type} value={form[key]} onChange={e => setForm({ ...form, [key]: e.target.value })} {...extra} />
      {extra.hint && <span style={{ fontSize: 11, color: t.textFaint }}>{extra.hint}</span>}
    </div>
  );

  return (
    <div>
      <h1 style={s.title}>Admit a learner</h1>
      <form onSubmit={submit} style={{ ...s.card, ...s.form }}>
        <h3 style={{ ...s.cardTitle, marginBottom: 0 }}>Learner</h3>
        <div style={s.grid}>
          {field('firstName', 'First name(s) *', 'text', { required: true })}
          {field('lastName', 'Last name *', 'text', { required: true })}
          <div style={s.field}>
            <label style={s.label}>Class *</label>
            <select style={s.input} value={classId} onChange={e => setClassId(e.target.value)} required>
              <option value="">— Choose —</option>
              {classes.map(c => <option key={c.classId} value={c.classId}>{classLabel(c)} · {c.academicYear}</option>)}
            </select>
          </div>
          <div style={s.field}>
            <label style={s.label}>Gender</label>
            <select style={s.input} value={form.gender} onChange={e => setForm({ ...form, gender: e.target.value })}>
              <option>Male</option><option>Female</option>
            </select>
          </div>
          {field('dateOfBirth', 'Date of birth', 'date')}
          <div style={s.field}>
            <label style={s.label}>Admission No.</label>
            <div style={{ ...s.input, display: 'flex', alignItems: 'center', gap: 8, opacity: 0.85, cursor: 'not-allowed', boxSizing: 'border-box' }}>
              <span aria-hidden>🔒</span><b>{next || '…'}</b>
            </div>
            <span style={{ fontSize: 11, color: t.textFaint }}>Given by the system when you admit — it can't be typed</span>
          </div>
          {field('admissionDate', 'Admission date', 'date', { hint: 'Empty = today' })}
        </div>
        <h3 style={{ ...s.cardTitle, margin: '8px 0 0' }}>Documents & numbers <span style={{ fontWeight: 400, color: t.textFaint, fontSize: 13 }}>(fill in what you have)</span></h3>
        <div style={s.grid}>
          {field('birthCertificateNumber', 'Birth certificate No.')}
          {field('kemisUli', 'KEMIS No. (ULI)')}
          {field('assessmentNumber', 'Assessment No.')}
          {field('previousSchool', 'Previous school')}
        </div>
        <div style={{ fontSize: 12, color: t.textFaint }}>Next: the learner's file opens so you can add the parents / guardians.</div>
        <div><button style={s.btn} type="submit" disabled={saving}>{saving ? 'Admitting…' : '+ Admit learner'}</button></div>
      </form>
    </div>
  );
}
