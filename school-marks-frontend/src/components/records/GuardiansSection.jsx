import { useState } from 'react';
import toast from 'react-hot-toast';
import { usePageStyles } from '../../styles/pageStyles';
import {
  lookupGuardian, addGuardian, updateGuardian, updateGuardianLink, removeGuardian,
} from '../../api/client';

const RELATIONSHIPS = ['Mother', 'Father', 'Guardian', 'Grandmother', 'Grandfather', 'Aunt', 'Uncle', 'Sibling', 'Other'];
const EMPTY = { phone: '', fullName: '', relationship: 'Mother', altPhone: '', email: '', residence: '', occupation: '', isPrimary: false };
const errMsg = (e, fallback) => e.response?.data?.message || fallback;

/**
 * Parents / guardians of one learner. A guardian is stored once and shared by
 * siblings: typing a phone number that's already registered offers to link
 * that person instead of creating a duplicate.
 */
export default function GuardiansSection({ studentId, studentName, guardians, canWrite, onChanged }) {
  const s = usePageStyles();
  const t = s.tokens;
  const [adding, setAdding]   = useState(false);
  const [form, setForm]       = useState(EMPTY);
  const [match, setMatch]     = useState(null);   // existing guardian with this phone
  const [checking, setChecking] = useState(false);
  const [busy, setBusy]       = useState(false);
  const [editing, setEditing] = useState(null);   // { guardianId, ...fields }

  const label = { fontSize: 11, fontWeight: 600, color: t.textMuted, marginBottom: 4, display: 'block',
                  textTransform: 'uppercase', letterSpacing: '0.05em' };
  const input = { ...s.input, width: '100%', boxSizing: 'border-box' };

  const checkPhone = async () => {
    const digits = form.phone.replace(/\D/g, '');
    if (digits.length < 9) { setMatch(null); return; }
    setChecking(true);
    try {
      const r = await lookupGuardian(form.phone);
      setMatch(r.status === 200 ? r.data : null);
    } catch { setMatch(null); }
    finally { setChecking(false); }
  };

  const reset = () => { setForm(EMPTY); setMatch(null); setAdding(false); };

  const submitNew = async (e) => {
    e.preventDefault();
    setBusy(true);
    try {
      await addGuardian(studentId, match
        ? { guardianId: match.guardianId, relationship: form.relationship, isPrimary: form.isPrimary }
        : form);
      toast.success(match ? `${match.fullName} linked` : 'Guardian added');
      reset();
      onChanged();
    } catch (err) { toast.error(errMsg(err, 'Could not add guardian')); }
    finally { setBusy(false); }
  };

  const makePrimary = async (g) => {
    setBusy(true);
    try { await updateGuardianLink(studentId, g.guardianId, { isPrimary: true }); toast.success(`${g.fullName} is now the first contact`); onChanged(); }
    catch (err) { toast.error(errMsg(err, 'Could not update')); }
    finally { setBusy(false); }
  };

  const unlink = async (g) => {
    const others = g.otherChildren?.length
      ? `\n\nThey stay linked to ${g.otherChildren.map(c => c.fullName).join(', ')}.`
      : '\n\nThey have no other children here, so their details will be deleted.';
    if (!window.confirm(`Remove ${g.fullName} as ${g.relationship.toLowerCase()} of ${studentName}?${others}`)) return;
    setBusy(true);
    try { await removeGuardian(studentId, g.guardianId); toast.success('Guardian removed'); onChanged(); }
    catch (err) { toast.error(errMsg(err, 'Could not remove guardian')); }
    finally { setBusy(false); }
  };

  const saveEdit = async () => {
    const g = guardians.find(x => x.guardianId === editing.guardianId);
    setBusy(true);
    try {
      const { guardianId, relationship, ...details } = editing;
      await updateGuardian(guardianId, details);
      if (relationship !== g.relationship) await updateGuardianLink(studentId, guardianId, { relationship });
      toast.success('Guardian updated');
      setEditing(null);
      onChanged();
    } catch (err) { toast.error(errMsg(err, 'Could not save')); }
    finally { setBusy(false); }
  };

  // withPhone=false in the add form: the phone is typed first, above, for the lookup
  const fields = (value, set, withPhone = true) => (
    <>
      {[
        ['fullName', 'Full name *'], ...(withPhone ? [['phone', 'Phone *']] : []), ['altPhone', 'Other phone'],
        ['email', 'Email'], ['residence', 'Residence'], ['occupation', 'Occupation'],
      ].map(([k, l]) => (
        <div key={k}>
          <label style={label}>{l}</label>
          <input style={input} value={value[k] || ''} onChange={e => set({ ...value, [k]: e.target.value })}
            required={k === 'fullName' || k === 'phone'} />
        </div>
      ))}
    </>
  );

  const relationshipSelect = (value, onChange) => (
    <select style={input} value={value} onChange={e => onChange(e.target.value)}>
      {RELATIONSHIPS.map(r => <option key={r}>{r}</option>)}
    </select>
  );

  return (
    <div style={{ border: `1.5px solid ${t.border}`, borderRadius: 14, overflow: 'hidden', marginBottom: 20 }}>
      <div style={{ padding: '11px 16px', background: t.rowAlt, borderBottom: `1px solid ${t.border}`,
                    display: 'flex', justifyContent: 'space-between', alignItems: 'center' }}>
        <span style={{ fontSize: 13, fontWeight: 700, color: t.textMuted }}>👪 Parents / Guardians ({guardians.length})</span>
        {canWrite && !adding && (
          <button style={s.editBtn} onClick={() => setAdding(true)}>+ Add</button>
        )}
      </div>

      <div style={{ padding: '12px 16px', display: 'flex', flexDirection: 'column', gap: 12 }}>
        {guardians.length === 0 && !adding && (
          <div style={{ fontSize: 13, color: t.textFaint }}>
            No guardians recorded yet.{canWrite ? ' Add the parent the school should call first.' : ''}
          </div>
        )}

        {guardians.map(g => editing?.guardianId === g.guardianId ? (
          <div key={g.guardianId} style={{ display: 'flex', flexDirection: 'column', gap: 10, padding: 12,
                                           border: `1px solid ${t.infoBorder}`, borderRadius: 10 }}>
            <div><label style={label}>Relationship to {studentName}</label>
              {relationshipSelect(editing.relationship, v => setEditing({ ...editing, relationship: v }))}</div>
            {fields(editing, setEditing)}
            {g.otherChildren?.length > 0 && (
              <div style={{ fontSize: 12, color: t.warningText }}>
                Changes to name and contacts also apply to {g.otherChildren.map(c => c.fullName).join(', ')}.
              </div>
            )}
            <div style={{ display: 'flex', gap: 8 }}>
              <button style={{ ...s.btn, padding: '8px 18px' }} disabled={busy} onClick={saveEdit}>{busy ? 'Saving…' : 'Save'}</button>
              <button style={{ ...s.btnCancel, padding: '8px 18px' }} onClick={() => setEditing(null)}>Cancel</button>
            </div>
          </div>
        ) : (
          <div key={g.guardianId} style={{ padding: '10px 12px', borderRadius: 10, border: `1px solid ${t.border}`,
                                           background: g.isPrimary ? t.accentSubtle : 'transparent' }}>
            <div style={{ display: 'flex', justifyContent: 'space-between', gap: 8, flexWrap: 'wrap' }}>
              <div>
                <span style={{ fontWeight: 700, color: t.text, fontSize: 14 }}>{g.fullName}</span>
                <span style={{ fontSize: 12, color: t.textFaint, marginLeft: 6 }}>{g.relationship}</span>
                {g.isPrimary && <span style={{ ...s.badge, marginLeft: 8, background: t.infoBg, color: t.infoText, fontSize: 11 }}>First contact</span>}
              </div>
              {canWrite && (
                <div style={{ display: 'flex', gap: 6 }}>
                  {!g.isPrimary && <button style={{ ...s.editBtn, padding: '4px 8px' }} disabled={busy}
                    onClick={() => makePrimary(g)} title="Call this person first">★</button>}
                  <button style={{ ...s.editBtn, padding: '4px 8px' }} disabled={busy}
                    onClick={() => setEditing({ guardianId: g.guardianId, relationship: g.relationship, fullName: g.fullName,
                      phone: g.phone || '', altPhone: g.altPhone || '', email: g.email || '', residence: g.residence || '',
                      occupation: g.occupation || '' })}>Edit</button>
                  <button style={{ ...s.removeBtn, padding: '4px 8px', fontSize: 12 }} disabled={busy}
                    onClick={() => unlink(g)}>Remove</button>
                </div>
              )}
            </div>
            <div style={{ fontSize: 13, color: t.text, marginTop: 6, display: 'flex', flexDirection: 'column', gap: 2 }}>
              <a href={`tel:${g.phone?.replace(/\s/g, '')}`} style={{ color: t.accent, fontWeight: 600, textDecoration: 'none' }}>📞 {g.phone}</a>
              {g.altPhone && <span>📞 {g.altPhone}</span>}
              {g.email && <span>✉️ {g.email}</span>}
              {g.residence && <span style={{ color: t.textMuted }}>📍 {g.residence}</span>}
              {g.occupation && <span style={{ color: t.textMuted }}>💼 {g.occupation}</span>}
            </div>
            {g.otherChildren?.length > 0 && (
              <div style={{ fontSize: 12, color: t.textFaint, marginTop: 6 }}>
                Also parent of: {g.otherChildren.map(c => `${c.fullName} (${c.admissionNumber}, ${c.className}${c.status !== 'Active' ? ', ' + c.status.toLowerCase() : ''})`).join('; ')}
              </div>
            )}
          </div>
        ))}

        {adding && (
          <form onSubmit={submitNew} style={{ display: 'flex', flexDirection: 'column', gap: 10, padding: 12,
                                              border: `1px dashed ${t.inputBorder}`, borderRadius: 10 }}>
            <div>
              <label style={label}>Phone * <span style={{ textTransform: 'none', fontWeight: 400 }}>(type it first — we check if this parent is already registered)</span></label>
              <input style={input} value={form.phone} placeholder="0712 345 678" required autoFocus
                onChange={e => { setForm({ ...form, phone: e.target.value }); setMatch(null); }}
                onBlur={checkPhone} />
              {checking && <div style={{ fontSize: 12, color: t.textFaint, marginTop: 4 }}>Checking…</div>}
            </div>

            {match ? (
              <div style={{ fontSize: 13, padding: 10, borderRadius: 8, background: t.infoBg, color: t.infoText }}>
                <strong>{match.fullName}</strong> is already registered with this number
                {match.children?.length > 0 && <> — parent of {match.children.map(c => `${c.fullName} (${c.admissionNumber})`).join(', ')}</>}.
                {' '}They will be linked; their details are not retyped.
              </div>
            ) : (
              fields(form, setForm, false)
            )}

            <div><label style={label}>Relationship to {studentName} *</label>
              {relationshipSelect(form.relationship, v => setForm({ ...form, relationship: v }))}</div>
            {guardians.length > 0 && (
              <label style={{ fontSize: 13, color: t.textMuted, display: 'flex', gap: 6, alignItems: 'center', cursor: 'pointer' }}>
                <input type="checkbox" checked={form.isPrimary} onChange={e => setForm({ ...form, isPrimary: e.target.checked })} />
                Make this the first contact
              </label>
            )}
            <div style={{ display: 'flex', gap: 8 }}>
              <button type="submit" style={{ ...s.btn, padding: '8px 18px' }} disabled={busy || checking}>
                {busy ? 'Saving…' : match ? `Link ${match.fullName.split(' ')[0]}` : 'Add guardian'}
              </button>
              <button type="button" style={{ ...s.btnCancel, padding: '8px 18px' }} onClick={reset}>Cancel</button>
            </div>
          </form>
        )}
      </div>
    </div>
  );
}
