import { useEffect, useState } from 'react';
import { Search, CheckCircle2, XCircle } from 'lucide-react';
import toast from 'react-hot-toast';
import { verifyTransferLetter, getTransferLetters } from '../../api/client';
import { useSuperTheme, fmtDateTime } from '../../components/superTheme';
import { PageHeader, Panel, Button, Empty, useInputStyle } from '../../components/superUi';

const FIELDS = [
  ['name', 'Name'], ['admissionNumber', 'Admission No.'], ['dateOfBirth', 'Date of birth'],
  ['joinedClass', 'Joined in class'], ['joinedMonth', 'Joined in'], ['leftMonth', 'Left in'],
  ['classLeft', 'Course completed'], ['kemis', 'KEMIS No.'], ['assessment', 'Assessment No.'],
];

/**
 * Checks the small 8-digit code printed at the bottom right of a transfer letter.
 * The code comes from the letter's details and a secret key, so an edited copy won't match.
 */
export default function TransferLettersPage() {
  const th = useSuperTheme();
  const t = th.t;
  const input = useInputStyle();
  const [code, setCode] = useState('');
  const [result, setResult] = useState(null);
  const [checking, setChecking] = useState(false);
  const [recent, setRecent] = useState(null);

  useEffect(() => {
    getTransferLetters().then(r => setRecent(r.data)).catch(() => toast.error('Could not load the letters'));
  }, []);

  const check = async (e) => {
    e?.preventDefault();
    const c = code.replace(/\D/g, '');
    if (c.length !== 8) { toast.error('The code has 8 digits'); return; }
    setChecking(true);
    try { setResult((await verifyTransferLetter(c)).data); }
    catch (err) { toast.error(err.response?.data?.message || 'Could not check'); }
    finally { setChecking(false); }
  };

  const letter = (l) => (
    <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(220px, 1fr))', gap: '6px 20px' }}>
      {FIELDS.filter(([k]) => l[k]).map(([k, label]) => (
        <div key={k} style={{ fontSize: 13.5 }}>
          <span style={{ color: t.textMuted }}>{label}: </span><b style={{ color: t.text }}>{l[k]}</b>
        </div>
      ))}
    </div>
  );

  return (
    <div>
      <PageHeader eyebrow="Records" title="Transfer letters"
        subtitle="Check the small 8-digit number at the bottom right of a transfer letter. Compare every detail shown here with the paper: if the number isn't found, or any detail differs, the letter was not issued that way by the school." />

      <Panel title="Check a letter" style={{ marginBottom: 18 }}>
        <form onSubmit={check} style={{ display: 'flex', gap: 10, flexWrap: 'wrap' }}>
          <input style={{ ...input, width: 220, fontFamily: th.mono, fontSize: 16, letterSpacing: '0.12em' }}
                 placeholder="8-digit code" inputMode="numeric" value={code} onChange={e => setCode(e.target.value)} />
          <Button type="submit" disabled={checking}><Search size={15} /> {checking ? 'Checking…' : 'Check'}</Button>
        </form>

        {result && (
          <div style={{ marginTop: 18 }}>
            {!result.found ? (
              <div style={{ display: 'flex', gap: 10, alignItems: 'center', color: t.danger, fontWeight: 700 }}>
                <XCircle size={20} /> No letter with code {result.code} was printed by the system. Treat it as not genuine.
              </div>
            ) : (
              <>
                <div style={{ display: 'flex', gap: 10, alignItems: 'center', color: t.successText, fontWeight: 700, marginBottom: 12 }}>
                  <CheckCircle2 size={20} /> Printed by the system — the paper must match these details exactly.
                </div>
                {letter(result.issues[0].letter)}
                <div style={{ fontSize: 12.5, color: t.textMuted, marginTop: 12 }}>
                  Printed {result.issues.length === 1 ? 'once' : `${result.issues.length} times`}: {result.issues.map(i => `${fmtDateTime(i.issuedAt)} by ${i.issuedBy || '—'}`).join(' · ')}
                </div>
                {result.issues.some(i => !i.intact) && (
                  <div style={{ color: t.danger, fontWeight: 700, marginTop: 8 }}>⚠️ This log entry was changed after printing. Investigate.</div>
                )}
              </>
            )}
          </div>
        )}
      </Panel>

      <Panel title="Recently printed">
        {!recent ? <Empty>Loading…</Empty> : recent.length === 0 ? <Empty>No transfer letters printed yet.</Empty> : (
          <div style={{ overflowX: 'auto' }}>
            <table style={{ width: '100%', borderCollapse: 'collapse', fontSize: 13.5 }}>
              <thead><tr style={{ color: t.textMuted, textAlign: 'left' }}>
                {['Code', 'Learner', 'Adm', 'Course completed', 'Left in', 'Printed', 'By'].map(h =>
                  <th key={h} style={{ padding: '8px 10px', borderBottom: `1px solid ${t.border}`, fontWeight: 600 }}>{h}</th>)}
              </tr></thead>
              <tbody>{recent.map((r, i) => (
                <tr key={i} style={{ cursor: 'pointer' }} onClick={() => { setCode(r.code); setResult({ code: r.code, found: true, issues: recent.filter(x => x.code === r.code) }); }}>
                  <td style={{ padding: '8px 10px', fontFamily: th.mono, color: th.gold, fontWeight: 700 }}>{r.code}</td>
                  <td style={{ padding: '8px 10px', color: t.text }}>{r.letter.name}</td>
                  <td style={{ padding: '8px 10px' }}>{r.letter.admissionNumber}</td>
                  <td style={{ padding: '8px 10px' }}>{r.letter.classLeft}</td>
                  <td style={{ padding: '8px 10px' }}>{r.letter.leftMonth}</td>
                  <td style={{ padding: '8px 10px', color: t.textMuted }}>{fmtDateTime(r.issuedAt)}</td>
                  <td style={{ padding: '8px 10px', color: t.textMuted }}>{r.issuedBy}</td>
                </tr>))}
              </tbody>
            </table>
          </div>
        )}
      </Panel>
    </div>
  );
}
