import { useEffect, useState } from 'react';
import { useNavigate, useSearchParams } from 'react-router-dom';
import { usePageStyles } from '../../styles/pageStyles';
import { findLearners } from '../../api/client';
import { LearnerList } from './recordsUi';

/** Search by name, admission number or a parent's phone number (any format). */
export default function FindLearnerPage() {
  const s = usePageStyles();
  const t = s.tokens;
  const navigate = useNavigate();
  const [params, setParams] = useSearchParams();
  const [q, setQ] = useState(params.get('q') || '');
  const [results, setResults] = useState([]);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState('');

  useEffect(() => {
    const query = q.trim();
    if (query.length < 2) { setResults([]); setError(''); return; }
    const timer = setTimeout(() => {
      setLoading(true); setError('');
      setParams({ q: query }, { replace: true });
      findLearners(query)
        .then(r => setResults(r.data))
        .catch(() => setError('Search failed. Check your connection and try again.'))
        .finally(() => setLoading(false));
    }, 300);
    return () => clearTimeout(timer);
  }, [q, setParams]);

  return (
    <div>
      <h1 style={s.title}>Find a learner</h1>
      <div style={{ display: 'flex', alignItems: 'center', gap: 12, background: t.surface, border: `2px solid ${t.accent}`,
                    borderRadius: 16, padding: '6px 18px', marginBottom: 18 }}>
        <span style={{ fontSize: 18 }}>🔎</span>
        <input value={q} onChange={e => setQ(e.target.value)} autoFocus
          placeholder="Name, admission number, or a parent's phone (e.g. 0712 345 678)"
          style={{ flex: 1, border: 0, outline: 'none', background: 'transparent', color: t.text, fontSize: 16, padding: '12px 0' }} />
      </div>
      <div style={s.card}>
        {q.trim().length < 2 ? <p style={s.empty}>Type at least two letters or digits.</p>
          : loading ? <p style={s.empty}>Searching…</p>
          : error ? <p style={{ ...s.empty, color: t.danger }}>{error}</p>
          : results.length === 0 ? <p style={s.empty}>No learner found for “{q.trim()}”.</p>
          : <>
              <h3 style={s.cardTitle}>{results.length} found</h3>
              <LearnerList students={results} s={s} t={t} onOpen={id => navigate(`/records/learner/${id}`)}
                extra={results.some(r => r.matchedGuardian) ? { title: 'Matched parent', render: r => r.matchedGuardian || '' } : null} />
            </>}
      </div>
    </div>
  );
}
