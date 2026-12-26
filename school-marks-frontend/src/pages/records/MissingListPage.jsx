import { useEffect, useState } from 'react';
import { useNavigate, useParams, Link } from 'react-router-dom';
import { usePageStyles } from '../../styles/pageStyles';
import { getMissingRecords } from '../../api/client';
import { LearnerList } from './recordsUi';

/** Active learners still missing one record. Open a learner, fill it in, come back. */
export default function MissingListPage() {
  const s = usePageStyles();
  const t = s.tokens;
  const { key } = useParams();
  const navigate = useNavigate();
  const [data, setData] = useState(null);
  const [error, setError] = useState('');

  useEffect(() => {
    setData(null); setError('');
    getMissingRecords(key).then(r => setData(r.data))
      .catch(e => setError(e.response?.data?.message || 'Could not load the list'));
  }, [key]);

  return (
    <div>
      <div style={{ fontSize: 13, color: t.textMuted, marginBottom: 8 }}>
        <Link to="/records" style={{ color: t.accent, textDecoration: 'none' }}>Front desk</Link> › Records to complete
      </div>
      <h1 style={s.title}>{data?.label || 'Records to complete'}</h1>
      <div style={s.card}>
        {error ? <p style={{ ...s.empty, color: t.danger }}>{error}</p>
          : !data ? <p style={s.empty}>Loading…</p>
          : data.students.length === 0 ? <p style={{ ...s.empty, color: t.successText }}>✓ Nothing missing. All learners have this record.</p>
          : <>
              <h3 style={s.cardTitle}>{data.students.length} learner{data.students.length === 1 ? '' : 's'} · open one to fill it in</h3>
              <LearnerList students={data.students} s={s} t={t} onOpen={id => navigate(`/records/learner/${id}?edit=1`)} />
            </>}
      </div>
    </div>
  );
}
