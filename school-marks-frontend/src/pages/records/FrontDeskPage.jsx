import { useEffect, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import toast from 'react-hot-toast';
import { usePageStyles } from '../../styles/pageStyles';
import { useAuth } from '../../context/AuthContext';
import { getOfficeSummary, getMyActivity, findLearners } from '../../api/client';
import { LearnerList } from './recordsUi';
import { canWriteRecords } from '../../utils/roles';

const GAP_ICON = { guardian: '👪', 'birth-cert': '🪪', dob: '🎂', kemis: '🔢', assessment: '📝' };

const greeting = () => {
  const h = Number(new Date().toLocaleString('en-GB', { hour: 'numeric', hour12: false, timeZone: 'Africa/Nairobi' }));
  return h < 12 ? 'Good morning' : h < 17 ? 'Good afternoon' : 'Good evening';
};

const whenLabel = (iso) => {
  const d = new Date(iso), now = new Date();
  const sameDay = d.toDateString() === now.toDateString();
  return sameDay ? d.toLocaleTimeString('en-GB', { hour: '2-digit', minute: '2-digit' })
                 : d.toLocaleDateString('en-GB', { day: 'numeric', month: 'short' });
};

/** The school office's home page. */
export default function FrontDeskPage() {
  const s = usePageStyles();
  const t = s.tokens;
  const { user } = useAuth();
  const navigate = useNavigate();
  const canWrite = canWriteRecords(user);
  const [sum, setSum] = useState(null);
  const [activity, setActivity] = useState([]);
  const [q, setQ] = useState('');
  const [results, setResults] = useState(null);   // null = no search yet

  // Live search: name, admission number or a parent's phone (any format)
  useEffect(() => {
    const query = q.trim();
    if (query.length < 2) { setResults(null); return; }
    const timer = setTimeout(() => {
      findLearners(query).then(r => setResults(r.data)).catch(() => setResults([]));
    }, 300);
    return () => clearTimeout(timer);
  }, [q]);

  useEffect(() => {
    getOfficeSummary().then(r => setSum(r.data)).catch(() => toast.error('Could not load the front desk'));
    getMyActivity().then(r => setActivity(r.data)).catch(() => {});
  }, []);

  const firstName = (user?.fullName || user?.username || '').split(' ')[0];
  const today = new Date().toLocaleDateString('en-GB', { weekday: 'long', day: 'numeric', month: 'long', timeZone: 'Africa/Nairobi' });
  const maxClass = Math.max(1, ...(sum?.byClass || []).map(c => c.count));

  const card = { ...s.card, borderRadius: 16, padding: 20, marginBottom: 0 };
  const action = (icon, title, sub, bg, to, show = true) => show && (
    <button onClick={() => navigate(to)} style={{ ...card, display: 'flex', gap: 14, alignItems: 'center', cursor: 'pointer',
      textAlign: 'left', font: 'inherit', color: t.text, width: '100%' }}>
      <span style={{ width: 46, height: 46, borderRadius: 12, background: bg, display: 'grid', placeItems: 'center', fontSize: 22, flexShrink: 0 }}>{icon}</span>
      <span><b style={{ display: 'block', fontSize: 15 }}>{title}</b><span style={{ color: t.textMuted, fontSize: 12 }}>{sub}</span></span>
    </button>
  );
  const stat = (value, label, extra) => (
    <div style={{ ...card, padding: 16 }}>
      <b style={{ fontSize: 26, display: 'block', color: t.text }}>{value ?? '—'}</b>
      <span style={{ fontSize: 12, color: t.textMuted }}>{label}</span>
      {extra}
    </div>
  );

  return (
    <div>
      <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'flex-end', gap: 12, flexWrap: 'wrap', marginBottom: 18 }}>
        <div>
          <h1 style={{ ...s.title, marginBottom: 4 }}>{greeting()}{firstName ? `, ${firstName}` : ''}</h1>
          <div style={{ color: t.textMuted, fontSize: 14 }}>{sum ? `${sum.academicYear} school year · ` : ''}{today}</div>
        </div>
        <span style={{ fontSize: 10, fontWeight: 800, letterSpacing: '.08em', color: t.accent, background: t.accentSubtle, padding: '5px 9px', borderRadius: 6 }}>FRONT DESK</span>
      </div>

      {/* Search: name, admission number or a parent's phone */}
      <form onSubmit={e => { e.preventDefault(); if (results?.length === 1) navigate(`/records/learner/${results[0].studentId}`); }}
        style={{ display: 'flex', alignItems: 'center', gap: 12, background: t.surface, border: `2px solid ${t.accent}`,
                 borderRadius: 16, padding: '6px 8px 6px 18px', marginBottom: 18 }}>
        <span style={{ fontSize: 18 }}>🔎</span>
        <input value={q} onChange={e => setQ(e.target.value)} autoFocus
          placeholder="Type a learner's name, admission number or a parent's phone…"
          style={{ flex: 1, border: 0, outline: 'none', background: 'transparent', color: t.text, fontSize: 16, padding: '10px 0' }} />
        {q && <button type="button" onClick={() => setQ('')} style={{ ...s.btnCancel, borderRadius: 12 }}>Clear</button>}
      </form>

      {results !== null && (
        <div style={{ ...card, marginBottom: 18 }}>
          {results.length === 0
            ? <p style={{ ...s.empty, padding: 12 }}>No learner found for “{q.trim()}”.</p>
            : <>
                <div style={{ fontSize: 13, color: t.textMuted, marginBottom: 10 }}>{results.length} found · click to open the learner's file</div>
                <LearnerList students={results} s={s} t={t} onOpen={id => navigate(`/records/learner/${id}`)}
                  extra={results.some(r => r.matchedGuardian) ? { title: 'Matched parent', render: r => r.matchedGuardian || '' } : null} />
              </>}
        </div>
      )}

      <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(230px, 1fr))', gap: 14, marginBottom: 16 }}>
        {action('➕', 'Admit a learner', sum ? `Next number: ${sum.nextAdmissionNumber}` : 'New admission', t.accentSubtle, '/records/admit', canWrite)}
        {action('📄', 'Print reports', 'Report cards, marklists', t.infoBg, '/records/reports')}
        {action('🗒️', 'Registers & lists', 'Registers, admission numbers, transfers', t.warningBg, '/records/lists')}
      </div>

      <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(160px, 1fr))', gap: 12, marginBottom: 16 }}>
        {stat(sum?.active, 'Learners in school')}
        {stat(sum?.admittedThisYear, `Joined in ${sum?.academicYear || 'this year'}`)}
        {stat(sum?.leftThisYear, `Left in ${sum?.academicYear || 'this year'}`)}
        {stat(sum ? `${sum.completePercent}%` : null, 'Records complete',
          <div style={{ height: 8, background: t.border, borderRadius: 9, overflow: 'hidden', marginTop: 8 }}>
            <i style={{ display: 'block', height: '100%', width: `${sum?.completePercent || 0}%`, background: t.accent, borderRadius: 9 }} />
          </div>)}
      </div>

      <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(340px, 1fr))', gap: 16 }}>
        <div style={card}>
          <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: 6 }}>
            <b style={{ fontSize: 15, color: t.text }}>Records to complete</b>
            <span style={{ ...s.badge, background: t.warningBg, color: t.warningText }}>Missing</span>
          </div>
          {!sum ? <div style={{ color: t.textFaint, padding: '10px 0' }}>Loading…</div> : sum.gaps.map((g, i) => (
            <button key={g.key} onClick={() => navigate(`/records/missing/${g.key}`)} disabled={g.missing === 0}
              style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: 10, width: '100%',
                       padding: '12px 0', border: 0, borderTop: i ? `1px solid ${t.border}` : 0, background: 'transparent',
                       font: 'inherit', color: t.text, cursor: g.missing ? 'pointer' : 'default', textAlign: 'left' }}>
              <span>{GAP_ICON[g.key]} {g.label}</span>
              {g.missing === 0
                ? <span style={{ color: t.successText, fontWeight: 700, fontSize: 13 }}>✓ All done</span>
                : <span style={{ whiteSpace: 'nowrap', fontSize: 13 }}><b>{g.missing}</b> of {g.of} <span style={{ color: t.accent, fontWeight: 700 }}>· Open list →</span></span>}
            </button>
          ))}
        </div>

        <div style={card}>
          <b style={{ fontSize: 15, color: t.text }}>Learners by class</b>
          <div style={{ marginTop: 8 }}>
            {(sum?.byClass || []).map(c => (
              <button key={c.classId} onClick={() => navigate(`/records/lists?type=register&class=${c.classId}`)}
                style={{ display: 'grid', gridTemplateColumns: '130px 1fr 34px', gap: 10, alignItems: 'center', width: '100%',
                         padding: '5px 0', border: 0, background: 'transparent', font: 'inherit', color: t.text, cursor: 'pointer', textAlign: 'left' }}>
                <span style={{ fontSize: 13 }}>{c.name.replace(' (JSS)', '')}</span>
                <span style={{ height: 10, background: t.border, borderRadius: 9, overflow: 'hidden' }}>
                  <i style={{ display: 'block', height: '100%', width: `${(100 * c.count) / maxClass}%`, background: t.accent, opacity: 0.6, borderRadius: 9 }} />
                </span>
                <b style={{ fontSize: 13, textAlign: 'right' }}>{c.count}</b>
              </button>
            ))}
          </div>

          <b style={{ fontSize: 15, display: 'block', marginTop: 16, color: t.text }}>Your recent activity</b>
          {activity.length === 0
            ? <div style={{ fontSize: 13, color: t.textFaint, padding: '8px 0' }}>Nothing yet.</div>
            : activity.map((a, i) => (
              <div key={i} style={{ display: 'flex', gap: 10, padding: '8px 0', borderTop: `1px solid ${t.border}`, fontSize: 13, color: t.text }}>
                <span style={{ flex: 1 }}>{a.description}</span>
                <small style={{ color: t.textFaint, whiteSpace: 'nowrap' }}>{whenLabel(a.timestamp)}</small>
              </div>
            ))}
        </div>
      </div>
    </div>
  );
}
