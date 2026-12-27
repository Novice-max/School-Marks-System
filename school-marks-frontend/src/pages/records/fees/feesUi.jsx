// Shared bits for the fee (black book) pages.

/** KSh with thousands separators; negative = credit shown as "Cr 1,000" */
export const ksh = (n) => n == null ? '—' : Number(n).toLocaleString('en-KE');
export const bal = (n) => n == null ? '—' : n < 0 ? `Cr ${Math.abs(n).toLocaleString('en-KE')}` : Number(n).toLocaleString('en-KE');

export const METHODS = [
  ['MPESA_PAYBILL', 'M-Pesa paybill'], ['MPESA_TILL', 'M-Pesa till'], ['CASH', 'Cash'], ['BANK', 'Bank'], ['CHEQUE', 'Cheque'],
];
export const METHOD_NAME = Object.fromEntries(METHODS);

export const ITEM_NAME = {
  REGISTRATION: 'Registration', TUITION: 'Tuition', TRANSPORT: 'Transport', LUNCH: 'Lunch',
  SATURDAY_CLASSES: 'Saturday classes', PROJECT_TRIP: 'Project / trip', UNIFORM: 'Uniform', OTHER: 'Other',
};

export const YEARS = ['2026', '2027'];

/** Receipts vs the manager's Excel "amount paid" */
export function MatchChip({ row, t }) {
  if (row.excelPaid == null) return <span style={{ color: t.textFaint, fontSize: 12 }}>not in Excel</span>;
  const diff = row.received - row.excelPaid;
  const [bg, fg, label] = diff === 0 ? [t.successBg, t.successText, '✓ matches']
    : diff < 0 ? [t.warningBg, t.warningText, `${ksh(-diff)} to enter`] : [t.dangerBg, t.danger, `${ksh(diff)} over Excel`];
  return <span style={{ background: bg, color: fg, fontSize: 12, fontWeight: 700, padding: '3px 8px', borderRadius: 999, whiteSpace: 'nowrap' }}>{label}</span>;
}

/** Opens a PDF blob in a new tab (or downloads it if pop-ups are blocked); saves other files. */
export function deliver(blob, name, type) {
  const url = URL.createObjectURL(new Blob([blob], { type }));
  const isPdf = type === 'application/pdf';
  if (!isPdf || !window.open(url, '_blank')) {
    const a = document.createElement('a');
    a.href = url; a.download = name;
    document.body.appendChild(a); a.click(); a.remove();
  }
  setTimeout(() => URL.revokeObjectURL(url), 60000);
}

/** Readable message from a failed request, including blob (file) responses. */
export async function errorText(e, fallback) {
  try {
    const d = e.response?.data;
    if (d instanceof Blob) return JSON.parse(await d.text()).message || fallback;
    return d?.message || fallback;
  } catch { return fallback; }
}

export const INVOICE_ITEMS = [
  ['REGISTRATION', 'Registration'], ['TUITION', 'Tuition'], ['TRANSPORT', 'Transport'], ['LUNCH', 'Lunch'],
  ['SATURDAY_CLASSES', 'Sat. classes'], ['PROJECT_TRIP', 'Project / trip'], ['UNIFORM', 'Uniform'],
];
