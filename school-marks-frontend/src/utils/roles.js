// Role helpers — one place for "where does this user belong?"

export const isSuperAdmin = (user) => user?.role === 'SUPERADMIN';
export const isAdminLike  = (user) => ['ADMIN', 'HEADTEACHER', 'SUPERADMIN'].includes(user?.role);
// A headteacher is a teacher with admin powers: both menus, one login.
export const isHeadteacher = (user) => user?.role === 'HEADTEACHER';
// The school office: student records + printing reports, marks read-only.
export const isSecretary  = (user) => user?.role === 'SECRETARY';

// Records: who may admit, edit, mark as left, manage guardians (the headteacher can only look)
export const canWriteRecords = (user) => ['SECRETARY', 'ADMIN', 'SUPERADMIN'].includes(user?.role);
// Marks editing on a student's profile stays with the admin side
export const canEditMarks    = (user) => ['ADMIN', 'HEADTEACHER', 'SUPERADMIN'].includes(user?.role);

export const roleLabel = (role) =>
  ({ SUPERADMIN: 'Superadmin', ADMIN: 'Admin', HEADTEACHER: 'Headteacher', TEACHER: 'Teacher', SECRETARY: 'Secretary' })[role] || role;

export function homeFor(role) {
  if (role === 'SUPERADMIN') return '/superadmin';
  if (role === 'ADMIN' || role === 'HEADTEACHER') return '/admin';
  if (role === 'SECRETARY') return '/records';
  return '/teacher';
}
