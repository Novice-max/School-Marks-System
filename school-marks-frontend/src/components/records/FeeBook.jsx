import { useEffect, useState } from 'react';
import { getFeeBook } from '../../api/client';
import { ksh, bal, ITEM_NAME, METHOD_NAME } from '../../pages/records/fees/feesUi';

/** A learner's black book page: per term, charges on the left (Dr), receipts on the right (Cr). */
export default function FeeBook({ studentId, s, t }) {
  const [book, setBook] = useState(null);
  const [error, setError] = useState('');
  useEffect(() => {
    getFeeBook(studentId).then(r => setBook(r.data)).catch(e => setError(e.response?.data?.message || 'Could not load fees'));
  }, [studentId]);

  if (error) return <p style={{ ...s.empty, color: t.danger }}>{error}</p>;
  if (!book) return <p style={s.empty}>Loading…</p>;
  if (book.terms.length === 0) return <p style={s.empty}>No fees recorded for this learner yet.</p>;

  const cell = { padding: '6px 10px', fontSize: 13.5, color: t.text, borderBottom: `1px solid ${t.border}` };
  const right = { ...cell, textAlign: 'right', fontVariantNumeric: 'tabular-nums' };

  return (
    <div style={{ display: 'grid', gap: 14 }}>
      <div style={{ fontSize: 15, color: t.text }}>
        Balance now: <b style={{ color: book.balance < 0 ? t.successText : book.balance > 0 ? t.warningText : t.text }}>
          {book.balance === 0 ? 'nothing owed' : book.balance < 0 ? `in credit ${ksh(-book.balance)}` : `owes ${ksh(book.balance)}`}</b>
      </div>
      {[...book.terms].reverse().map(tm => (
        <div key={`${tm.year}-${tm.term}`} style={{ border: `1px solid ${t.border}`, borderRadius: 12, overflow: 'hidden' }}>
          <div style={{ display: 'flex', justifyContent: 'space-between', padding: '10px 14px', background: t.accentSubtle, fontWeight: 700, color: t.text }}>
            <span>Term {tm.term} · {tm.year} {tm.closed && <span style={{ color: t.textMuted, fontWeight: 500 }}>· 🔒 closed</span>}</span>
            <span>c/d {bal(tm.cd)}</span>
          </div>
          <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(280px, 1fr))' }}>
            <table style={{ width: '100%', borderCollapse: 'collapse' }}>
              <thead><tr><th style={{ ...cell, textAlign: 'left', color: t.textMuted }}>Dr · charged</th><th style={{ ...right, color: t.textMuted }}>KSh</th></tr></thead>
              <tbody>
                <tr><td style={cell}>BBF (balance brought forward)</td><td style={right}>{bal(tm.bd)}</td></tr>
                {tm.charges.map((c, k) => <tr key={k}><td style={cell}>{c.name || ITEM_NAME[c.item] || c.item}</td><td style={right}>{ksh(c.amount)}</td></tr>)}
                <tr><td style={{ ...cell, fontWeight: 700 }}>Charged this term</td><td style={{ ...right, fontWeight: 700 }}>{ksh(tm.charged)}</td></tr>
              </tbody>
            </table>
            <table style={{ width: '100%', borderCollapse: 'collapse', borderLeft: `1px solid ${t.border}` }}>
              <thead><tr><th style={{ ...cell, textAlign: 'left', color: t.textMuted }}>Cr · receipts</th><th style={{ ...right, color: t.textMuted }}>KSh</th></tr></thead>
              <tbody>
                {tm.receipts.length === 0 && <tr><td style={{ ...cell, color: t.textFaint }} colSpan={2}>No receipts entered</td></tr>}
                {tm.receipts.map(r => (
                  <tr key={r.receiptId}>
                    <td style={cell}>No. {r.receiptNo} · {r.date} <span style={{ color: t.textMuted }}>{METHOD_NAME[r.method] || ''}</span></td>
                    <td style={right}>{ksh(r.amount)}</td>
                  </tr>))}
                <tr><td style={{ ...cell, fontWeight: 700 }}>Received this term</td><td style={{ ...right, fontWeight: 700 }}>{ksh(tm.received)}</td></tr>
              </tbody>
            </table>
          </div>
        </div>
      ))}
    </div>
  );
}
