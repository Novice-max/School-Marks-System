// Role helpers — one place for "where does this user belong?"

export const isSuperAdmin = (user) => user?.role === 'SUPERADMIN';
export const isAdminLike  = (user) => ['ADMIN', 'HEADTEACHER', 'SUPERADMIN'].includes(user?.role);
// A headteacher is a teacher with admin powers: both menus, one login.
export const isHeadteacher = (user) => user?.role === 'HEADTEACHER';

export const roleLabel = (role) =>
  ({ SUPERADMIN: 'Superadmin', ADMIN: 'Admin', HEADTEACHER: 'Headteacher', TEACHER: 'Teacher' })[role] || role;

export function homeFor(role) {
  if (role === 'SUPERADMIN') return '/superadmin';
  if (role === 'ADMIN' || role === 'HEADTEACHER') return '/admin';
  return '/teacher';
}
