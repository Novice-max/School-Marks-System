import toast from 'react-hot-toast';

/** A file name Windows and phones accept: no \ / : * ? " < > |, single spaces. */
export function safeName(name) {
  return String(name).replace(/[\\/:*?"<>|]+/g, ' ').replace(/\s+/g, ' ').trim();
}

/**
 * Saves a file from the server under a proper name (e.g. "Black book Grade 4 2026.pdf").
 * Files are always downloaded, never opened from a blob: tab, because a PDF saved from
 * such a tab gets a random code as its name.
 */
export function saveFile(blob, name, type) {
  const file = type ? new Blob([blob], { type }) : blob;
  const url = URL.createObjectURL(file);
  const a = document.createElement('a');
  a.href = url;
  a.download = safeName(name);
  document.body.appendChild(a);
  a.click();
  a.remove();
  setTimeout(() => URL.revokeObjectURL(url), 60000);
  toast.success(`Downloaded: ${safeName(name)}`, { duration: 2500 });
}
