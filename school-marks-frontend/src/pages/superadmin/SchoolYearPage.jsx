import { useEffect, useMemo, useState } from 'react';
import { ArrowRight, GraduationCap, AlertTriangle, CheckCircle2, Lock, RotateCcw, UserRound, Crown } from 'lucide-react';
import toast from 'react-hot-toast';
import {
  getPromotionPreview, runPromotion, getUndoStatus, undoPromotion,
  getClasses, getTeachers, setClassTeacher, getAcademicYears,
  getHeadteacher, setHeadteacher, getTeachersWithStatus, getClassTeachers,
} from '../../api/client';

const TERMS = [1, 2, 3];
import { useSuperTheme } from '../../components/superTheme';
import { PageHeader, Panel, Button, Pill, Modal, Empty, useInputStyle } from '../../components/superUi';

const gradeName = g =>
  g === -2 ? 'Playgroup' : g === -1 ? 'PP1' : g === 0 ? 'PP2' : `Grade ${g}`;

/**
 * Year-end: promote every student one grade, graduate Grade 9, close the year.
 * Also where the superadmin assigns class teachers (their names print on marklists).
 */
export default function SchoolYearPage() {
  const th = useSuperTheme();
  const t = th.t;
  const input = useInputStyle();

  const [preview, setPreview]   = useState(null);
  const [undo, setUndo]         = useState(null);
  const [years, setYears]       = useState([]);
  const [classes, setClasses]   = useState([]);
  const [teachers, setTeachers] = useState([]);
  const [loading, setLoading]   = useState(true);
  const [busy, setBusy]         = useState('');
  const [confirmOpen, setConfirmOpen] = useState(false);
  const [typed, setTyped]       = useState('');
  const [undoOpen, setUndoOpen] = useState(false);
  const [result, setResult]     = useState(null);
  const [head, setHead]         = useState(null);       // { academicYear, terms: [{term, teacherId?, name?}] }
  const [headPick, setHeadPick] = useState('');
  const [headFrom, setHeadFrom] = useState(1);          // "from Term N"
  const [ctMap, setCtMap]       = useState({});         // classId → [t1, t2, t3] teacher ids
  const [headOpen, setHeadOpen] = useState(false);
  const [logins, setLogins]     = useState([]);         // teachers with an active login

  const load = async () => {
    setLoading(true);
    try {
      const [p, u, y, c, tc, h, ws, ct] = await Promise.all([
        getPromotionPreview(), getUndoStatus(), getAcademicYears(), getClasses(), getTeachers(),
        getHeadteacher(), getTeachersWithStatus(), getClassTeachers(),
      ]);
      setPreview(p.data); setUndo(u.data); setYears(y.data); setClasses(c.data); setTeachers(tc.data);
      setHead(h.data);
      const lastHead = h.data.terms?.[2]?.teacherId;
      setHeadPick(lastHead ? String(lastHead) : '');
      setCtMap(Object.fromEntries(ct.data.map(r => [r.classId, r.terms])));
      setLogins(ws.data.filter(x => x.username && x.isActive !== false)
        .sort((a, b) => `${a.lastName} ${a.firstName}`.localeCompare(`${b.lastName} ${b.firstName}`)));
    } catch (err) {
      toast.error(err.response?.data?.message || 'Failed to load the school year');
    } finally { setLoading(false); }
  };
  useEffect(() => { load(); }, []);

  const current = years.find(y => y.isCurrent);
  const currentClasses = useMemo(() =>
    classes.filter(c => current && c.academicYear === current.academicYear)
           .sort((a, b) => a.gradeLevel - b.gradeLevel), [classes, current]);
  const sortedTeachers = useMemo(() =>
    [...teachers].sort((a, b) => `${a.lastName} ${a.firstName}`.localeCompare(`${b.lastName} ${b.firstName}`)), [teachers]);
  const assignedCount = currentClasses.filter(c => (ctMap[c.classId] || [])[0]).length;
  const teacherName = id => {
    const x = teachers.find(tc => tc.teacherId === id);
    return x ? `${x.firstName} ${x.lastName}` : null;
  };
  const headInTerm = term => head?.terms?.find(x => x.term === term);
  const currentHeadName = headInTerm(3)?.name;

  const doPromote = async () => {
    setBusy('run');
    try {
      const { data } = await runPromotion(preview.fromYear);
      setResult(data);
      setConfirmOpen(false); setTyped('');
      toast.success(`${data.promoted} promoted, ${data.graduated} graduated`);
      await load();
    } catch (err) {
      toast.error(err.response?.data?.message || 'Promotion failed — nothing was changed');
    } finally { setBusy(''); }
  };

  const doUndo = async () => {
    setBusy('undo');
    try {
      await undoPromotion(undo.toYear);
      setUndoOpen(false); setResult(null);
      toast.success(`Promotion undone — ${undo.fromYear} is open again`);
      await load();
    } catch (err) {
      toast.error(err.response?.data?.message || 'Undo failed — nothing was changed');
    } finally { setBusy(''); }
  };

  const saveHead = async () => {
    setBusy('head');
    try {
      const { data } = await setHeadteacher(headFrom, headPick ? Number(headPick) : null);
      setHead(data); setHeadOpen(false);
      toast.success(pickedName ? `${pickedName} is headteacher from Term ${headFrom}` : `No headteacher from Term ${headFrom}`);
    } catch (err) {
      toast.error(err.response?.data?.message || 'Could not change the headteacher');
    } finally { setBusy(''); }
  };
  const pickedName = (() => {
    const x = logins.find(l => String(l.teacherId) === headPick);
    return x ? `${x.firstName} ${x.lastName}` : null;
  })();

  const assign = async (cls, term, teacherId) => {
    setBusy(`ct-${cls.classId}`);
    try {
      const { data } = await setClassTeacher(cls.classId, term, teacherId ? Number(teacherId) : null);
      setCtMap(m => ({ ...m, [cls.classId]: data.terms }));
      toast.success(teacherId
        ? `${teacherName(Number(teacherId))} → ${gradeName(cls.gradeLevel)}, from Term ${term}`
        : `Class teacher cleared for ${gradeName(cls.gradeLevel)}, from Term ${term}`);
    } catch (err) {
      toast.error(err.response?.data?.message || 'Could not save the class teacher');
    } finally { setBusy(''); }
  };

  if (loading && !preview) return <Empty>Loading the school year…</Empty>;

  const stat = (label, value, color) => (
    <div style={{ padding: '14px 16px', borderRadius: 12, background: t.rowAlt, minWidth: 0 }}>
      <div style={{ fontSize: 11.5, fontWeight: 700, color: t.textMuted, textTransform: 'uppercase', letterSpacing: '.06em' }}>{label}</div>
      <div style={{ fontSize: 26, fontWeight: 800, color: color || t.text, marginTop: 4, fontFamily: th.mono }}>{value}</div>
    </div>
  );

  const th_ = { textAlign: 'left', padding: '10px 14px', fontSize: 11.5, fontWeight: 700, color: t.textMuted,
                textTransform: 'uppercase', letterSpacing: '.05em', borderBottom: `1px solid ${t.border}` };
  const td = { padding: '11px 14px', fontSize: 14, color: t.text, borderBottom: `1px solid ${t.border}` };

  return (
    <div>
      <PageHeader
        eyebrow="Year-end"
        title="School year"
        subtitle="Move every student up one grade, graduate Grade 9 and close the year. Closed years stay fully printable but their marks become read-only."
        actions={current && (
          <Pill color={th.goldStrong} bg={th.goldSoft} mono style={{ fontSize: 12.5, padding: '5px 12px' }}>
            Current year · {current.academicYear}
          </Pill>
        )}
      />

      {result && (
        <div style={{ display: 'flex', gap: 12, alignItems: 'flex-start', padding: '14px 16px', borderRadius: 12,
                      marginBottom: 16, background: t.successBg, border: `1px solid ${t.successBorder}`, color: t.successText }}>
          <CheckCircle2 size={20} style={{ flexShrink: 0, marginTop: 1 }} />
          <div style={{ fontSize: 14 }}>
            <b>{result.fromYear} is closed and {result.toYear} is the current year.</b>{' '}
            {result.promoted} students promoted, {result.graduated} graduated, {result.classesCreated} classes created.
            Assign class teachers below, then open the system to the school.
          </div>
        </div>
      )}

      {/* ── Promotion ── */}
      {preview && preview.canRun && (
        <Panel title={`Promote ${preview.fromYear} → ${preview.toYear}`} pad={0}
               style={{ borderTop: `3px solid ${th.gold}`, marginBottom: 16 }}
               right={<Pill mono>Preview · nothing has changed yet</Pill>}>
          <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(150px, 1fr))', gap: 12, padding: 16 }}>
            {stat('Promoted', preview.toPromote, th.gold)}
            {stat('Graduating', preview.toGraduate, t.successText)}
            {stat(`Left in ${preview.fromYear}`, preview.leftThisYear, t.textMuted)}
            {stat(`New ${preview.toYear} classes`, preview.classesToCreate)}
          </div>
          <div style={{ overflowX: 'auto' }}>
            <table style={{ width: '100%', borderCollapse: 'collapse' }}>
              <thead><tr>
                <th style={th_}>{preview.fromYear} class</th>
                <th style={{ ...th_, textAlign: 'right' }}>Students</th>
                <th style={th_}></th>
                <th style={th_}>Goes to</th>
              </tr></thead>
              <tbody>
                {preview.moves.map(m => (
                  <tr key={m.fromClassId}>
                    <td style={{ ...td, fontWeight: 700 }}>{m.fromClass}</td>
                    <td style={{ ...td, textAlign: 'right', fontFamily: th.mono }}>{m.students}</td>
                    <td style={{ ...td, width: 30, color: t.textFaint }}><ArrowRight size={16} /></td>
                    <td style={td}>
                      {m.action === 'GRADUATE'
                        ? <span style={{ display: 'inline-flex', alignItems: 'center', gap: 6, color: t.successText, fontWeight: 700 }}>
                            <GraduationCap size={16} /> Graduates (records kept)
                          </span>
                        : <span style={{ display: 'inline-flex', alignItems: 'center', gap: 8 }}>
                            {m.toClass}
                            {!m.toClassExists && <Pill color={th.goldStrong} bg={th.goldSoft}>new class</Pill>}
                          </span>}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
          <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', gap: 12,
                        flexWrap: 'wrap', padding: 16 }}>
            <span style={{ fontSize: 13, color: t.textMuted, display: 'inline-flex', alignItems: 'center', gap: 6 }}>
              <Lock size={14} /> {preview.fromYear} marks become read-only. Undo is possible until anything happens in {preview.toYear}.
            </span>
            <Button onClick={() => setConfirmOpen(true)}>Promote to {preview.toYear}</Button>
          </div>
        </Panel>
      )}

      {preview && !preview.canRun && !(undo && undo.canUndo) && (
        <Panel title="Promotion" style={{ marginBottom: 16 }}>
          <div style={{ display: 'flex', gap: 10, color: t.textMuted, fontSize: 14 }}>
            <AlertTriangle size={18} style={{ color: th.gold, flexShrink: 0 }} />
            <div>{preview.blockers.map(b => <div key={b}>{b}</div>)}</div>
          </div>
        </Panel>
      )}

      {/* ── Undo ── */}
      {undo && undo.canUndo && (
        <Panel title={`Undo promotion ${undo.fromYear} → ${undo.toYear}`} style={{ marginBottom: 16 }}
               right={<Button variant="danger" onClick={() => setUndoOpen(true)}><RotateCcw size={15} /> Undo</Button>}>
          <div style={{ fontSize: 14, color: t.textMuted }}>
            Nothing has happened in {undo.toYear} yet, so the promotion can still be reversed exactly:
            students return to their {undo.fromYear} classes and {undo.fromYear} reopens.
            Undo locks permanently once the first {undo.toYear} exam, assignment or admission exists.
          </div>
        </Panel>
      )}

      {/* ── Headteacher ── */}
      <Panel title={`Headteacher · ${head?.academicYear || ''}`} style={{ marginBottom: 16 }}
             right={currentHeadName
               ? <Pill color={th.goldStrong} bg={th.goldSoft}><Crown size={12} /> {currentHeadName}</Pill>
               : <Pill>Not chosen</Pill>}>
        <div style={{ display: 'grid', gridTemplateColumns: 'repeat(3, minmax(0, 1fr))', gap: 10, marginBottom: 14 }}>
          {TERMS.map(term => (
            <div key={term} style={{ padding: '10px 12px', borderRadius: 10, background: t.rowAlt }}>
              <div style={{ fontSize: 11.5, fontWeight: 700, color: t.textMuted, textTransform: 'uppercase', letterSpacing: '.05em' }}>Term {term}</div>
              <div style={{ fontSize: 14, fontWeight: 700, color: headInTerm(term)?.name ? t.text : t.textFaint, marginTop: 3 }}>
                {headInTerm(term)?.name ? `Tr. ${headInTerm(term).name}` : '—'}
              </div>
            </div>
          ))}
        </div>
        <div style={{ display: 'flex', gap: 10, alignItems: 'center', flexWrap: 'wrap' }}>
          <select style={{ ...input, width: 'auto' }} value={headFrom} disabled={busy === 'head'}
                  onChange={e => setHeadFrom(Number(e.target.value))}>
            {TERMS.map(term => <option key={term} value={term}>From Term {term}</option>)}
          </select>
          <select style={{ ...input, maxWidth: 340 }} value={headPick} disabled={busy === 'head'}
                  onChange={e => setHeadPick(e.target.value)}>
            <option value="">— No headteacher —</option>
            {logins.map(l => (
              <option key={l.teacherId} value={l.teacherId}>{l.firstName} {l.lastName} · {l.username}</option>
            ))}
          </select>
          <Button disabled={busy === 'head' || headPick === String(headInTerm(headFrom)?.teacherId || '')}
                  onClick={() => setHeadOpen(true)}>Save</Button>
        </div>
        <p style={{ margin: '10px 0 0', fontSize: 13, color: t.textMuted, lineHeight: 1.5 }}>
          The headteacher keeps their own classes and gains the school admin area (assignments, exams,
          teacher profiles, reports) on their next sign-in. Each term's report cards print that term's
          headteacher, so earlier terms keep the name of whoever led them. The activity log stays yours only.
        </p>
      </Panel>

      <Modal open={headOpen} onClose={() => busy !== 'head' && setHeadOpen(false)}
             title={pickedName ? `${pickedName} as headteacher from Term ${headFrom}?` : `No headteacher from Term ${headFrom}?`} width={480}>
        <p style={{ margin: 0, fontSize: 14, color: t.textMuted, lineHeight: 1.5 }}>
          {pickedName
            ? <>{headFrom === 3 ? 'Term 3' : `Terms ${headFrom}–3`} will print <b style={{ color: t.text }}>Tr. {pickedName}</b>
                {headFrom > 1 ? <>; Term{headFrom > 2 ? 's 1–2 keep their' : ' 1 keeps its'} headteacher</> : null}.
                Their login gains admin powers{currentHeadName && currentHeadName !== pickedName ? <>, and <b style={{ color: t.text }}>{currentHeadName}</b> goes back to a normal teacher</> : null}.</>
            : <>{headFrom === 3 ? 'Term 3' : `Terms ${headFrom}–3`} will print no headteacher name.</>}
        </p>
        <div style={{ display: 'flex', justifyContent: 'flex-end', gap: 8, marginTop: 18 }}>
          <Button variant="ghost" disabled={busy === 'head'} onClick={() => setHeadOpen(false)}>Cancel</Button>
          <Button disabled={busy === 'head'} onClick={saveHead}>{busy === 'head' ? 'Saving…' : 'Confirm'}</Button>
        </div>
      </Modal>

      {/* ── Class teachers ── */}
      <Panel title={`Class teachers · ${current ? current.academicYear : ''}`} pad={0}
             right={<Pill mono>{assignedCount}/{currentClasses.length} assigned</Pill>}>
        <p style={{ margin: 0, padding: '12px 16px 4px', fontSize: 13, color: t.textMuted, lineHeight: 1.5 }}>
          Set Term 1 and the later terms follow. When a teacher is replaced, change the term they took over
          from; earlier terms keep the old name on their report cards and marklists.
        </p>
        {currentClasses.length === 0 ? <Empty>No classes in the current year.</Empty> : (
          <div style={{ overflowX: 'auto' }}>
            <table style={{ width: '100%', borderCollapse: 'collapse' }}>
              <thead><tr>
                <th style={th_}>Class</th>
                {TERMS.map(term => <th key={term} style={th_}>Term {term}</th>)}
              </tr></thead>
              <tbody>
                {currentClasses.map(c => (
                  <tr key={c.classId}>
                    <td style={{ ...td, fontWeight: 700, width: '16%' }}>{gradeName(c.gradeLevel)}</td>
                    {TERMS.map(term => {
                      const id = (ctMap[c.classId] || [])[term - 1];
                      return (
                        <td key={term} style={td}>
                          <div style={{ display: 'flex', alignItems: 'center', gap: 8 }}>
                            <UserRound size={15} style={{ color: id ? th.gold : t.textFaint, flexShrink: 0 }} />
                            <select style={{ ...input, minWidth: 0 }} disabled={busy === `ct-${c.classId}`}
                                    value={id || ''} onChange={e => assign(c, term, e.target.value)}>
                              <option value="">— Not assigned —</option>
                              {sortedTeachers.map(tc => (
                                <option key={tc.teacherId} value={tc.teacherId}>{tc.firstName} {tc.lastName}</option>
                              ))}
                            </select>
                          </div>
                        </td>
                      );
                    })}
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </Panel>

      {/* ── Confirm promotion: type the year ── */}
      <Modal open={confirmOpen} onClose={() => { if (!busy) { setConfirmOpen(false); setTyped(''); } }}
             title={`Promote all students to ${preview?.toYear}?`} width={460}>
        <p style={{ margin: '0 0 12px', fontSize: 14, color: t.textMuted, lineHeight: 1.5 }}>
          {preview?.toPromote} students move up one grade, {preview?.toGraduate} graduate, and{' '}
          <b style={{ color: t.text }}>{preview?.fromYear} closes</b>. Take a fresh database backup first.
        </p>
        <label style={{ fontSize: 12.5, fontWeight: 700, color: t.textMuted }}>
          Type <span style={{ fontFamily: th.mono, color: th.gold }}>PROMOTE {preview?.fromYear}</span> to confirm
        </label>
        <input style={{ ...input, marginTop: 6, fontFamily: th.mono }} value={typed} autoFocus
               onChange={e => setTyped(e.target.value)} placeholder={`PROMOTE ${preview?.fromYear}`} />
        <div style={{ display: 'flex', justifyContent: 'flex-end', gap: 8, marginTop: 18 }}>
          <Button variant="ghost" disabled={!!busy} onClick={() => { setConfirmOpen(false); setTyped(''); }}>Cancel</Button>
          <Button disabled={typed.trim() !== `PROMOTE ${preview?.fromYear}` || !!busy} onClick={doPromote}>
            {busy === 'run' ? 'Promoting…' : `Promote to ${preview?.toYear}`}
          </Button>
        </div>
      </Modal>

      <Modal open={undoOpen} onClose={() => !busy && setUndoOpen(false)} title="Undo the promotion?" width={440}>
        <p style={{ margin: 0, fontSize: 14, color: t.textMuted, lineHeight: 1.5 }}>
          Every student returns to their {undo?.fromYear} class, graduations are reversed, the empty{' '}
          {undo?.toYear} classes are removed and {undo?.fromYear} reopens.
        </p>
        <div style={{ display: 'flex', justifyContent: 'flex-end', gap: 8, marginTop: 18 }}>
          <Button variant="ghost" disabled={!!busy} onClick={() => setUndoOpen(false)}>Cancel</Button>
          <Button variant="danger" disabled={!!busy} onClick={doUndo}>{busy === 'undo' ? 'Undoing…' : 'Undo promotion'}</Button>
        </div>
      </Modal>
    </div>
  );
}
