import { useEffect, useState } from 'react';
import { getClasses, downloadMarklist, downloadTermReport, getAcademicYears } from '../api/client';
import api from '../api/client';
import { usePageStyles } from '../styles/pageStyles';
import toast from 'react-hot-toast';
import { saveFile } from '../utils/files';

const savePdf = (blob, filename) => saveFile(blob, filename, 'application/pdf');

// Preview only: opens the PDF in a tab to look at. Saving from that tab gives a random name,
// so the Download button next to it is the one that names the file.
function previewPdf(blob) {
  const url = URL.createObjectURL(new Blob([blob], { type: 'application/pdf' }));
  window.open(url, '_blank');
  setTimeout(() => URL.revokeObjectURL(url), 60000);
}

const classLabel = c =>
  c.gradeLevel === -2 ? `Playgroup — ${c.academicYear}` :
  c.gradeLevel === -1 ? 'PP1 (Pre-Primary 1)' :
  c.gradeLevel === 0  ? 'PP2 (Pre-Primary 2)' :
  c.gradeLevel <= 6   ? `Grade ${c.gradeLevel} (Primary)` :
                        `Grade ${c.gradeLevel} (JSS)`;

// ── Bouncing dots — shown inside the active button while it's loading ──
function LoadingDots() {
  return (
    <span style={{ display: 'inline-flex', alignItems: 'center', gap: 4, marginLeft: 6 }}>
      <span className="rp-dot" />
      <span className="rp-dot rp-dot-2" />
      <span className="rp-dot rp-dot-3" />
    </span>
  );
}

export default function ReportsPage() {
  const s = usePageStyles();
  const t = s.tokens;

  const [classes,     setClasses]     = useState([]);
  const [exams,       setExams]       = useState([]);
  const [students,    setStudents]    = useState([]);
  const [loading,     setLoading]     = useState('');

  const [listClass,   setListClass]   = useState('');
  const [listExam,    setListExam]    = useState('');

  const [cardClass,   setCardClass]   = useState('');
  const [cardStudent, setCardStudent] = useState('');
  const [cardTerm,    setCardTerm]    = useState('1');
  // One academic year for the whole page. Past (closed) years are an archive:
  // same reports, read-only data. Defaults to the current year.
  const [years,       setYears]       = useState([]);
  const [year,        setYear]        = useState('');
  const cardYear   = year;
  const schoolYear = year;
  const [schoolTerm,  setSchoolTerm]  = useState('1');
  const [schoolExam,  setSchoolExam]  = useState('Opener');

  // Admin-only page (teachers no longer have Reports; the API enforces it too)
  useEffect(() => {
    getClasses()
      .then(r => setClasses(r.data))
      .catch(() => toast.error('Failed to load classes'));
    getAcademicYears()
      .then(r => {
        setYears(r.data);
        const cur = r.data.find(y => y.isCurrent) || r.data[0];
        if (cur) setYear(cur.academicYear);
      })
      .catch(() => toast.error('Failed to load academic years'));
  }, []);

  const yearClasses = classes
    .filter(c => c.academicYear === year)
    .sort((a, b) => a.gradeLevel - b.gradeLevel);
  const selectedYear = years.find(y => y.academicYear === year);
  const isArchive = selectedYear && selectedYear.status === 'CLOSED';

  const changeYear = (y) => {
    setYear(y);
    setListClass(''); setListExam(''); setCardClass(''); setCardStudent('');
  };

  useEffect(() => {
    if (!listClass) { setExams([]); return; }
    api.get('/admin/exams').then(r => {
      const filtered = r.data.filter(e => e.classRoom?.classId == listClass);
      setExams(filtered);
    });
  }, [listClass]);

  useEffect(() => {
    if (!cardClass) { setStudents([]); return; }
    api.get(`/records/students/class/${cardClass}`).then(r => setStudents(r.data));
  }, [cardClass]);

  const shortCls = (id) => { const c = classes.find(x => x.classId == id); return c ? (c.gradeLevel === -2 ? 'Playgroup' : c.gradeLevel === -1 ? 'PP1' : c.gradeLevel === 0 ? 'PP2' : `Grade ${c.gradeLevel}`) : ''; };
  const examLabel = () => { const e = exams.find(x => x.examId == listExam); return e ? `${e.examName} Term ${e.term} ${e.academicYear}` : `exam ${listExam}`; };
  const studentLabel = () => { const st = students.find(x => x.studentId == cardStudent); return st ? `${st.admissionNumber} ${st.firstName} ${st.lastName}` : `learner ${cardStudent}`; };

  const dlMarklist = async () => {
    if (!listExam) { toast.error('Select an exam'); return; }
    setLoading('list');
    try {
      const { data } = await downloadMarklist(listExam);
      savePdf(data, `Marklist ${shortCls(listClass)} ${examLabel()}.pdf`);
    } catch { toast.error('Failed to generate marklist'); }
    finally { setLoading(''); }
  };

  const previewMarklist = async () => {
    if (!listExam) { toast.error('Select an exam'); return; }
    setLoading('listPreview');
    try {
      const { data } = await downloadMarklist(listExam);
      previewPdf(data);
    } catch { toast.error('Failed to generate marklist preview'); }
    finally { setLoading(''); }
  };

  const dlTermReport = async () => {
    if (!cardClass || !cardStudent) { toast.error('Select class and student'); return; }
    setLoading('sheet');
    try {
      const { data } = await downloadTermReport(cardStudent, cardClass, cardTerm, cardYear);
      savePdf(data, `Report card ${studentLabel()} Term ${cardTerm} ${cardYear}.pdf`);
    } catch { toast.error('No exam data found for this term — ensure marks are entered'); }
    finally { setLoading(''); }
  };

  const previewTermReport = async () => {
    if (!cardClass || !cardStudent) { toast.error('Select class and student'); return; }
    setLoading('sheetPreview');
    try {
      const { data } = await downloadTermReport(cardStudent, cardClass, cardTerm, cardYear);
      previewPdf(data);
    } catch { toast.error('No exam data found — ensure marks are entered'); }
    finally { setLoading(''); }
  };

  const dlAllReportCards = async () => {
    if (!cardClass) { toast.error('Select a class'); return; }
    setLoading('allCards');
    try {
      const { data } = await api.get(
        `/reports/termreport/class/${cardClass}/${cardTerm}/${cardYear}`,
        { responseType: 'blob' }
      );
      savePdf(data, `Report cards ${shortCls(cardClass)} Term ${cardTerm} ${cardYear}.pdf`);
    } catch { toast.error('Failed — ensure marks are entered for this term'); }
    finally { setLoading(''); }
  };

  const dlSchoolReport = async () => {
    setLoading('school');
    try {
      const { data } = await api.get(
        `/reports/school/${schoolYear}/${schoolTerm}/${schoolExam}`,
        { responseType: 'blob' }
      );
      savePdf(data, `School report ${schoolExam} Term ${schoolTerm} ${schoolYear}.pdf`);
    } catch { toast.error('Failed — ensure exams exist for the selected period'); }
    finally { setLoading(''); }
  };

  const busy = !!loading;

  // Active button: full opacity + animated dots
  // Idle button during busy: muted so user knows it's not their turn
  const btnStyle = (base, key) => ({
    ...base,
    opacity: busy && loading !== key ? 0.45 : 1,
    cursor: busy ? 'not-allowed' : 'pointer',
    transition: 'opacity 0.2s',
    display: 'flex',
    alignItems: 'center',
    justifyContent: 'center',
  });

  // Label + animated dots if this button is the active one
  const btnContent = (key, idleLabel) =>
    loading === key
      ? <><span>Generating</span><LoadingDots /></>
      : idleLabel;

  const rc = {
    grid:     { display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(300px,1fr))', gap: 24 },
    card:     { ...s.card, padding: 28, display: 'flex', flexDirection: 'column', gap: 10, borderRadius: 14 },
    cardIcon: { fontSize: 36 },
    cardDesc: { fontSize: 13, color: t.textFaint, marginBottom: 8 },
    label:    { fontSize: 12, fontWeight: 600, color: t.textMuted },
    select:   { ...s.input, fontSize: 13 },
    btn:      { ...s.btn, marginTop: 8, width: '100%', textAlign: 'center', justifyContent: 'center' },
    btnGreen: { ...s.btn, marginTop: 8, background: t.successText, width: '100%', textAlign: 'center', justifyContent: 'center' },
    btnOutline: {
      ...s.btn, marginTop: 8,
      background: 'transparent',
      border: `1.5px solid ${t.border}`,
      color: t.textMuted,
      width: '100%', textAlign: 'center', justifyContent: 'center',
    },
  };

  return (
    <div>
      {/* ── Keyframes injected once — bouncing dot animation ── */}
      <style>{`
        @keyframes rpDotBounce {
          0%, 80%, 100% { transform: translateY(0); opacity: 0.3; }
          40%            { transform: translateY(-5px); opacity: 1; }
        }
        .rp-dot {
          display: inline-block;
          width: 5px; height: 5px;
          border-radius: 50%;
          background: currentColor;
          animation: rpDotBounce 1.2s ease-in-out infinite;
        }
        .rp-dot-2 { animation-delay: 0.15s; }
        .rp-dot-3 { animation-delay: 0.30s; }
      `}</style>

      <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', gap: 12, flexWrap: 'wrap' }}>
        <h1 style={s.title}>📄 Reports</h1>
        <label style={{ display: 'flex', alignItems: 'center', gap: 8, fontSize: 13, fontWeight: 700, color: t.textMuted }}>
          Academic year
          <select style={{ ...rc.select, marginBottom: 0, width: 'auto', minWidth: 150 }} value={year}
            onChange={e => changeYear(e.target.value)} disabled={busy}>
            {years.map(y => (
              <option key={y.academicYear} value={y.academicYear}>
                {y.academicYear}{y.isCurrent ? ' · current' : y.status === 'CLOSED' ? ' · archive' : ''}
              </option>
            ))}
          </select>
        </label>
      </div>

      {isArchive && (
        <div style={{ display: 'flex', alignItems: 'center', gap: 10, padding: '12px 16px', borderRadius: 10,
                      margin: '4px 0 18px', background: t.warningBg, border: `1px solid ${t.warningBorder}`,
                      color: t.warningText, fontSize: 14 }}>
          <span style={{ fontSize: 18 }}>🗄️</span>
          <span><b>Archive · {year} · read-only.</b> These reports are printed exactly as the year closed.
          Marks from {year} can no longer be changed.</span>
        </div>
      )}

      <div style={rc.grid}>

        {/* ── CLASS MARKLIST ── */}
        <div style={rc.card}>
          <div style={rc.cardIcon}>📋</div>
          <h3 style={s.cardTitle}>Class Marklist</h3>
          <p style={rc.cardDesc}>Full marklist with positions, averages and grades</p>

          <label style={rc.label}>Class</label>
          <select style={rc.select} value={listClass}
            onChange={e => { setListClass(e.target.value); setListExam(''); }}
            disabled={busy}>
            <option value="">Select class</option>
            {yearClasses.map(c => (
              <option key={c.classId} value={c.classId}>
                {classLabel(c)}
              </option>
            ))}
          </select>

          <label style={rc.label}>Exam</label>
          <select style={rc.select} value={listExam}
            onChange={e => setListExam(e.target.value)}
            disabled={busy}>
            <option value="">Select exam</option>
            {exams.map(e => (
              <option key={e.examId} value={e.examId}>
                {e.examName} T{e.term} {e.academicYear}
              </option>
            ))}
          </select>

          <div style={{ display: 'flex', gap: 8 }}>
            <button style={{ ...btnStyle(rc.btn, 'list'), flex: 1 }}
              onClick={dlMarklist} disabled={busy}>
              {btnContent('list', '⬇️ Download')}
            </button>
            <button style={{ ...btnStyle(rc.btnOutline, 'listPreview'), flex: 1 }}
              onClick={previewMarklist} disabled={busy}>
              {btnContent('listPreview', '👁️ Preview')}
            </button>
          </div>
        </div>

        {/* ── STUDENT REPORT CARD ── */}
        <div style={rc.card}>
          <div style={rc.cardIcon}>👤</div>
          <h3 style={s.cardTitle}>Student Report Card</h3>
          <p style={rc.cardDesc}>Full term report combining all exam marks for the selected term</p>

          <label style={rc.label}>Class</label>
          <select style={rc.select} value={cardClass}
            onChange={e => { setCardClass(e.target.value); setCardStudent(''); }}
            disabled={busy}>
            <option value="">Select class</option>
            {yearClasses.map(c => (
              <option key={c.classId} value={c.classId}>
                {classLabel(c)}
              </option>
            ))}
          </select>

          <label style={rc.label}>Student</label>
          <select style={rc.select} value={cardStudent}
            onChange={e => setCardStudent(e.target.value)}
            disabled={busy}>
            <option value="">Select student</option>
            {students.map(st => (
              <option key={st.studentId} value={st.studentId}>
                {st.firstName} {st.lastName} ({st.admissionNumber})
              </option>
            ))}
          </select>

          <label style={rc.label}>Term</label>
          <select style={rc.select} value={cardTerm}
            onChange={e => setCardTerm(e.target.value)}
            disabled={busy}>
            <option value="1">Term 1</option>
            <option value="2">Term 2</option>
            <option value="3">Term 3</option>
          </select>


          {/* Single student row: Download + Preview */}
          <div style={{ display: 'flex', gap: 8 }}>
            <button style={{ ...btnStyle(rc.btn, 'sheet'), flex: 1 }}
              onClick={dlTermReport} disabled={busy}>
              {btnContent('sheet', '⬇️ Download')}
            </button>
            <button style={{ ...btnStyle(rc.btnOutline, 'sheetPreview'), flex: 1 }}
              onClick={previewTermReport} disabled={busy}>
              {btnContent('sheetPreview', '👁️ Preview')}
            </button>
          </div>

          {/* Entire class — full width */}
          <button style={btnStyle(rc.btnGreen, 'allCards')}
            onClick={dlAllReportCards}
            disabled={busy || !cardClass}>
            {btnContent('allCards', '📦 Download Entire Class')}
          </button>

          <p style={{ fontSize: 11, color: t.textFaint, marginTop: 2 }}>
            Use <strong>Preview</strong> to confirm a student's marks before downloading.
            "Entire Class" generates one print-ready PDF for the whole class.
          </p>
        </div>

        {/* ── SCHOOL-WIDE REPORT ── */}
        <div style={{ ...rc.card, borderTop: `4px solid ${t.accent}` }}>
          <div style={rc.cardIcon}>🏫</div>
          <h3 style={s.cardTitle}>School-Wide Report</h3>
          <p style={rc.cardDesc}>
            Complete report for all classes (PP1–Grade 9) for a given exam period
          </p>


          <label style={rc.label}>Term</label>
          <select style={rc.select} value={schoolTerm}
            onChange={e => setSchoolTerm(e.target.value)}
            disabled={busy}>
            <option value="1">Term 1</option>
            <option value="2">Term 2</option>
            <option value="3">Term 3</option>
          </select>

          <label style={rc.label}>Exam</label>
          <select style={rc.select} value={schoolExam}
            onChange={e => setSchoolExam(e.target.value)}
            disabled={busy}>
            <option>Opener</option>
            <option>Mid-Term</option>
            <option>End-Term</option>
          </select>

          <button style={btnStyle({ ...rc.btn, background: t.accent }, 'school')}
            onClick={dlSchoolReport} disabled={busy}>
            {btnContent('school', '⬇️ Download School Report')}
          </button>
        </div>

      </div>
    </div>
  );
}