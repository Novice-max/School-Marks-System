import { BrowserRouter, Routes, Route, Navigate } from 'react-router-dom';
import { Toaster } from 'react-hot-toast';
import { AuthProvider, useAuth } from './context/AuthContext';
import { ThemeProvider, OfficeTheme } from './context/ThemeContext';
import { homeFor } from './utils/roles';
import ErrorBoundary from './components/ErrorBoundary';
import Layout from './components/Layout';
import SessionWarning from './components/SessionWarning';
import SuperLayout from './components/SuperLayout';
import TeacherDashboard     from './pages/teacher/TeacherDashboard';
import LoginPage            from './pages/LoginPage';
import ChangePasswordPage   from './pages/ChangePasswordPage';
import AdminDashboard       from './pages/admin/AdminDashboard';
import ClassesPage          from './pages/admin/ClassesPage';
import TeachersPage         from './pages/admin/TeachersPage';
import StudentsPage         from './pages/admin/StudentsPage';
import ExamsPage            from './pages/admin/ExamsPage';
import AssignmentsPage      from './pages/admin/AssignmentsPage';
import ReportsPage          from './pages/ReportsPage';
import MarkEntryPage        from './pages/teacher/MarkEntryPage';
import TeacherAnalyticsPage from './pages/teacher/TeacherAnalyticsPage';
import SettingsPage         from './pages/SettingsPage';
import ControlRoom          from './pages/superadmin/ControlRoom';
import ActivityLog          from './pages/superadmin/ActivityLog';
import AdminsPage           from './pages/superadmin/AdminsPage';
import SubjectsManager      from './pages/superadmin/SubjectsManager';
import SchoolYearPage       from './pages/superadmin/SchoolYearPage';
import TransferLettersPage  from './pages/superadmin/TransferLettersPage';
import FrontDeskPage        from './pages/records/FrontDeskPage';
import AdmitPage            from './pages/records/AdmitPage';
import LearnerFilePage      from './pages/records/LearnerFilePage';
import MissingListPage      from './pages/records/MissingListPage';
import RegistersPage        from './pages/records/RegistersPage';
import FeesPage, { FeesHome } from './pages/records/fees/FeesPage';
import ClassFeesPage        from './pages/records/fees/ClassFeesPage';

const ADMIN_ROLES   = ['ADMIN', 'HEADTEACHER', 'SUPERADMIN'];   // superadmin can do everything an admin can
const TEACHER_ROLES = ['TEACHER', 'HEADTEACHER'];                // the headteacher still teaches
const SUPER_ROLES   = ['SUPERADMIN'];
const RECORDS_ROLES = ['SECRETARY', 'ADMIN', 'HEADTEACHER', 'SUPERADMIN']; // the headteacher sees records read-only
const FEES_ROLES    = ['SECRETARY', 'SUPERADMIN'];
const ANY_ROLE      = ['TEACHER', 'HEADTEACHER', 'ADMIN', 'SUPERADMIN', 'SECRETARY'];

/**
 * roles: who may open this page. Anyone else is sent to their own home.
 * shell: which layout wraps it ('school' = sidebar layout, 'super' = Control Room).
 */
function PrivateRoute({ children, roles = ANY_ROLE, shell = 'school' }) {
  const { user } = useAuth();
  if (!user) return <Navigate to="/login" replace />;
  if (user.isFirstLogin) return <Navigate to="/change-password" replace />;
  if (!roles.includes(user.role)) return <Navigate to={homeFor(user.role)} replace />;
  if (shell === 'super') return <SuperLayout>{children}</SuperLayout>;
  // The school office (secretary) gets its own teal look
  return <OfficeTheme active={user.role === 'SECRETARY'}><Layout>{children}</Layout></OfficeTheme>;
}

function AppRoutes() {
  const { user } = useAuth();

  // (The old 10-minute browser "keep-alive" ping was removed: it only ran while
  //  someone had the site open, and the external uptime monitor now does that job.)

  return (
    <Routes>
      <Route path="/login" element={user ? <Navigate to={homeFor(user.role)} replace /> : <LoginPage />} />
      <Route path="/change-password" element={user ? <ChangePasswordPage /> : <Navigate to="/login" replace />} />

      {/* ── Control Room (superadmin only, own layout) ── */}
      <Route path="/superadmin"          element={<PrivateRoute roles={SUPER_ROLES} shell="super"><ControlRoom /></PrivateRoute>} />
      <Route path="/superadmin/activity" element={<PrivateRoute roles={SUPER_ROLES} shell="super"><ActivityLog /></PrivateRoute>} />
      <Route path="/superadmin/letters"  element={<PrivateRoute roles={SUPER_ROLES} shell="super"><TransferLettersPage /></PrivateRoute>} />
      <Route path="/superadmin/admins"   element={<PrivateRoute roles={SUPER_ROLES} shell="super"><AdminsPage /></PrivateRoute>} />
      <Route path="/superadmin/subjects" element={<PrivateRoute roles={SUPER_ROLES} shell="super"><SubjectsManager /></PrivateRoute>} />
      <Route path="/superadmin/school-year" element={<PrivateRoute roles={SUPER_ROLES} shell="super"><SchoolYearPage /></PrivateRoute>} />

      {/* ── School admin ── */}
      <Route path="/admin"             element={<PrivateRoute roles={ADMIN_ROLES}><AdminDashboard /></PrivateRoute>} />
      <Route path="/admin/teachers"    element={<PrivateRoute roles={ADMIN_ROLES}><TeachersPage /></PrivateRoute>} />
      <Route path="/admin/students"    element={<PrivateRoute roles={ADMIN_ROLES}><StudentsPage /></PrivateRoute>} />
      <Route path="/admin/classes"     element={<PrivateRoute roles={ADMIN_ROLES}><ClassesPage /></PrivateRoute>} />
      <Route path="/admin/exams"       element={<PrivateRoute roles={ADMIN_ROLES}><ExamsPage /></PrivateRoute>} />
      <Route path="/admin/assignments" element={<PrivateRoute roles={ADMIN_ROLES}><AssignmentsPage /></PrivateRoute>} />
      <Route path="/admin/reports"     element={<PrivateRoute roles={ADMIN_ROLES}><ReportsPage /></PrivateRoute>} />
      {/* Old bookmark → subjects now live in the Control Room */}
      <Route path="/admin/subjects"    element={<Navigate to={user?.role === 'SUPERADMIN' ? '/superadmin/subjects' : '/admin'} replace />} />

      {/* ── School office (secretary): student records + reports ── */}
      <Route path="/records"                element={<PrivateRoute roles={RECORDS_ROLES}><FrontDeskPage /></PrivateRoute>} />
      <Route path="/records/admit"          element={<PrivateRoute roles={RECORDS_ROLES}><AdmitPage /></PrivateRoute>} />
      <Route path="/records/lists"          element={<PrivateRoute roles={RECORDS_ROLES}><RegistersPage /></PrivateRoute>} />
      <Route path="/records/learner/:id"    element={<PrivateRoute roles={RECORDS_ROLES}><LearnerFilePage /></PrivateRoute>} />
      <Route path="/records/missing/:key"   element={<PrivateRoute roles={RECORDS_ROLES}><MissingListPage /></PrivateRoute>} />
      <Route path="/records/fees"           element={<PrivateRoute roles={FEES_ROLES}><FeesHome /></PrivateRoute>} />
      <Route path="/records/fees/:year"     element={<PrivateRoute roles={FEES_ROLES}><FeesPage /></PrivateRoute>} />
      <Route path="/records/fees/:year/:term/class/:classId" element={<PrivateRoute roles={FEES_ROLES}><ClassFeesPage /></PrivateRoute>} />
      <Route path="/records/reports"        element={<PrivateRoute roles={RECORDS_ROLES}><ReportsPage /></PrivateRoute>} />

      {/* ── Teacher (no Reports page — downloads are admin-only) ── */}
      <Route path="/teacher"           element={<PrivateRoute roles={TEACHER_ROLES}><TeacherDashboard /></PrivateRoute>} />
      <Route path="/teacher/marks"     element={<PrivateRoute roles={TEACHER_ROLES}><MarkEntryPage /></PrivateRoute>} />
      <Route path="/teacher/analytics" element={<PrivateRoute roles={TEACHER_ROLES}><TeacherAnalyticsPage /></PrivateRoute>} />
      <Route path="/teacher/reports"   element={<Navigate to="/teacher" replace />} />

      <Route path="/settings" element={<PrivateRoute><SettingsPage /></PrivateRoute>} />

      <Route path="*" element={<Navigate to={user ? homeFor(user.role) : '/login'} replace />} />
    </Routes>
  );
}

export default function App() {
  return (
    <ErrorBoundary>
      <AuthProvider>
        <ThemeProvider>
          <BrowserRouter>
            <Toaster position="top-right" />
            <SessionWarning />
            <AppRoutes />
          </BrowserRouter>
        </ThemeProvider>
      </AuthProvider>
    </ErrorBoundary>
  );
}
