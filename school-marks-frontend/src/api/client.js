import axios from 'axios';

const api = axios.create({
  // VITE_API_URL lets a local run point at a local backend (staging);
  // without it, production as before.
  baseURL: import.meta.env.VITE_API_URL || 'https://school-marks-system-production.up.railway.app/api',
  headers: { 'Content-Type': 'application/json' },
});

api.interceptors.request.use(config => {
  const token = sessionStorage.getItem('token');
  if (token) config.headers.Authorization = `Bearer ${token}`;
  return config;
});

// 401 = token missing/expired/invalid (backend now answers 401, not 403) → back to login.
// 403 = logged in but not allowed → stays on the page; the caller shows the message.
api.interceptors.response.use(
  res => res,
  err => {
    const url = err.config?.url || '';
    const isAuthCall = url.includes('/auth/login') || url.includes('/auth/logout');
    if (err.response?.status === 401 && !isAuthCall && sessionStorage.getItem('token')) {
      sessionStorage.clear();
      // Password reset by an admin while signed in → explain that instead of "session expired"
      const resetRequired = err.response?.data?.code === 'PASSWORD_CHANGE_REQUIRED';
      sessionStorage.setItem('sessionExpired', resetRequired ? 'reset' : 'true');
      window.location.href = '/login';
    }
    return Promise.reject(err);
  }
);

// ── Auth ──
export const login          = (data) => api.post('/auth/login', data);
export const changePassword = (data) => api.post('/auth/change-password', data);
export const refreshSession = ()     => api.post('/auth/refresh');
export const logoutSession  = (reason) => api.post('/auth/logout', { reason });

// ── Admin ──
export const getTeachers             = ()          => api.get('/admin/teachers');
export const createTeacher           = (data)      => api.post('/admin/teachers', data);
export const getClasses              = ()          => api.get('/admin/classes');
export const createClass             = (data)      => api.post('/admin/classes', data);
export const getStudentsByClass      = (classId)   => api.get(`/records/students/class/${classId}`);
export const getSubjects             = ()          => api.get('/admin/subjects');
export const getExams                = ()          => api.get('/admin/exams');
export const createExam              = (data)      => api.post('/admin/exams', data);
export const assignTeacher           = (data)      => api.post('/admin/assign', data);
export const getAssignmentsByTeacher = (tid)       => api.get(`/admin/assignments/teacher/${tid}`);
export const removeAssignment        = (id)        => api.delete(`/admin/assign/${id}`);
export const getAssignmentTerms      = ()          => api.get('/admin/assignments/terms');
// body: { fromYear, fromTerm, toYear, toTerm, dryRun }
export const copyAssignmentsToTerm   = (body)      => api.post('/admin/assignments/copy-term', body);

export const updateTeacher       = (id, data) => api.put(`/admin/teachers/${id}`, data);

// ── Records (students, guardians) — secretary + admins; headteacher read-only ──
export const getNextAdmissionNumber = ()               => api.get('/records/next-admission-number');
export const getOfficeSummary       = ()               => api.get('/records/summary');
export const getMissingRecords      = (key)            => api.get(`/records/missing/${key}`);
export const getMyActivity          = ()               => api.get('/records/my-activity');
export const findLearners           = (q)              => api.get('/records/find', { params: { q } });
export const getClassLists          = (classId)        => api.get('/records/lists/classes', { params: classId ? { classId } : {} });
export const getMovement            = (year, term)     => api.get('/records/movement', { params: { year, term } });
export const printOfficeList = (type, params)        => api.get(`/records/print/${type}`, { params, responseType: 'blob' });
export const getLearnerExams        = (id)             => api.get(`/records/students/${id}/exams`);
export const getLearnerExamMarks    = (id, examId)     => api.get(`/records/students/${id}/marks/${examId}`);
export const searchStudents         = (q)              => api.get('/records/students/search', { params: { q } });
export const getStudentProfile      = (id)             => api.get(`/records/students/${id}`);
export const admitStudent           = (data)           => api.post('/records/students', data);
export const updateStudent          = (id, data)       => api.put(`/records/students/${id}`, data);
export const markStudentLeft        = (id)             => api.post(`/records/students/${id}/leave`);
export const getTransferLetterInfo = (id)           => api.get(`/records/students/${id}/transfer-letter`);
export const printTransferLetter   = (id, data)     => api.post(`/records/students/${id}/transfer-letter`, data, { responseType: 'blob' });
export const reactivateStudent      = (id)             => api.post(`/records/students/${id}/reactivate`);
export const getLatestMarks         = (id)             => api.get(`/records/students/${id}/latest-marks`);
export const lookupGuardian         = (phone)          => api.get('/records/guardians/lookup', { params: { phone } });
export const addGuardian            = (studentId, d)   => api.post(`/records/students/${studentId}/guardians`, d);
export const updateGuardian         = (guardianId, d)  => api.put(`/records/guardians/${guardianId}`, d);
export const updateGuardianLink     = (sid, gid, d)    => api.put(`/records/students/${sid}/guardians/${gid}`, d);
export const removeGuardian         = (sid, gid)       => api.delete(`/records/students/${sid}/guardians/${gid}`);
export const updateClass         = (id, data) => api.put(`/admin/classes/${id}`, data);

// ── Analytics ──
export const getGradeDistribution = (examId)           => api.get(`/admin/analytics/grade-distribution/${examId}`);
export const getSubjectAverages   = (examId, classId)   => api.get(`/admin/analytics/subject-averages/${examId}/${classId}`);
export const getFullMarklist      = (examId)            => api.get(`/admin/analytics/marklist/${examId}`);
export const getClassTrend        = (classId)           => api.get(`/admin/analytics/class-trend/${classId}`);
export const getStudentHistory    = (studentId)         => api.get(`/admin/analytics/student/${studentId}`);

// ── Teacher ──
export const getMyAssignments    = ()                  => api.get('/teacher/assignments');
export const enterMark           = (data)              => api.post('/teacher/marks', data);
export const enterMarksBulk      = (data)              => api.post('/teacher/marks/bulk', data);
export const getTeacherStudents  = (classId)           => api.get(`/teacher/students/class/${classId}`);
export const getSubjectAnalytics = (examId, subjectId) => api.get(`/teacher/analytics/subject/${examId}/${subjectId}`);

// ── Reports ──
export const downloadMarklist  = (examId)             => api.get(`/reports/marklist/${examId}`, { responseType: 'blob' });
export const downloadMarksheet = (studentId, examId)  => api.get(`/reports/marksheet/${studentId}/${examId}`, { responseType: 'blob' });
export const downloadTermReport = (studentId, classId, term, academicYear) =>
  api.get(`/reports/termreport/${studentId}/${classId}/${term}/${academicYear}`, { responseType: 'blob' });

// ── Superadmin (Control Room) ──
export const getOverview         = ()            => api.get('/superadmin/overview');
export const getAuditLog         = (params)      => api.get('/superadmin/audit', { params });
export const getAuditActors      = ()            => api.get('/superadmin/audit/actors');
export const exportAuditLog      = (params)      => api.get('/superadmin/audit/export', { params, responseType: 'blob' });
export const getAdmins           = ()            => api.get('/superadmin/admins');
export const createAdmin         = (data)        => api.post('/superadmin/admins', data);
export const updateAdmin         = (id, data)    => api.put(`/superadmin/admins/${id}`, data);
export const setAdminActive      = (id, active)  => api.post(`/superadmin/admins/${id}/${active ? 'activate' : 'deactivate'}`);
export const resetAdminPassword  = (id)          => api.post(`/superadmin/admins/${id}/reset-password`);
export const verifyTransferLetter  = (code)        => api.get('/superadmin/transfer-letters/verify', { params: { code } });
export const getTransferLetters    = ()            => api.get('/superadmin/transfer-letters');
export const getAllSubjects      = ()            => api.get('/superadmin/subjects');
export const createSubject       = (data)        => api.post('/superadmin/subjects', data);
export const renameSubject       = (id, data)    => api.put(`/superadmin/subjects/${id}`, data);
export const archiveSubject      = (id)          => api.post(`/superadmin/subjects/${id}/archive`);
export const restoreSubject      = (id)          => api.post(`/superadmin/subjects/${id}/restore`);

export default api;

// ── Academic years & year-end promotion ──
export const getAcademicYears    = ()             => api.get('/admin/academic-years');
export const getPromotionPreview = ()             => api.get('/superadmin/promotion/preview');
export const runPromotion        = (fromYear)     => api.post('/superadmin/promotion/run', { fromYear });
export const getUndoStatus       = ()             => api.get('/superadmin/promotion/undo');
export const undoPromotion       = (toYear)       => api.post('/superadmin/promotion/undo', { toYear });
// Class teachers and headteacher are recorded per term (1–3); changing a term also
// updates the later terms that continued the previous person.
export const getClassTeachers    = ()             => api.get('/superadmin/class-teachers');
export const setClassTeacher     = (classId, term, teacherId) => api.put(`/superadmin/classes/${classId}/class-teacher`, { term, teacherId });
export const getHeadteacher      = ()             => api.get('/superadmin/headteacher');
export const setHeadteacher      = (fromTerm, teacherId) => api.put('/superadmin/headteacher', { fromTerm, teacherId });
export const getTeachersWithStatus = ()           => api.get('/admin/teachers/with-status');

// ── Fees (black book): secretary + superadmin ──
export const getFeeTerm        = (year, term)            => api.get(`/fees/terms/${year}/${term}`);
export const getFeeLearners    = (year, term, classId)   => api.get(`/fees/terms/${year}/${term}/learners`, { params: classId ? { classId } : {} });
export const getFeeBook        = (studentId)             => api.get(`/fees/students/${studentId}`);
export const getFeeReceipts    = (studentId, year, term) => api.get(`/fees/students/${studentId}/receipts`, { params: { year, term } });
export const addFeeReceipt     = (data)                  => api.post('/fees/receipts', data);
export const updateFeeReceipt  = (id, data)              => api.put(`/fees/receipts/${id}`, data);
export const deleteFeeReceipt  = (id)                    => api.delete(`/fees/receipts/${id}`);
export const getBlackBookPdf   = (year, classId)         => api.get(`/fees/years/${year}/class/${classId}/black-book`, { responseType: 'blob' });
export const getFeeYears       = ()                      => api.get('/fees/years');
export const getFeeClasses     = (year)                  => api.get(`/fees/years/${year}/classes`);
export const getInvoice        = (year, term, classId)   => api.get(`/fees/terms/${year}/${term}/class/${classId}/invoice`);
export const setFeeCharge      = (data)                  => api.put('/fees/charges', data);
export const copyPrevInvoice   = (year, term, classId)   => api.post(`/fees/terms/${year}/${term}/class/${classId}/copy-previous`);
export const setClassItem      = (year, term, classId, data) => api.post(`/fees/terms/${year}/${term}/class/${classId}/set-item`, data);
export const setSponsored      = (studentId, sponsored)  => api.put(`/fees/students/${studentId}/sponsored`, { sponsored });
export const getInvoicePdf     = (year, term, classId)   => api.get(`/fees/terms/${year}/${term}/invoice.pdf`, { params: classId ? { classId } : {}, responseType: 'blob' });
export const setFeeExtras      = (studentId, data)      => api.put(`/fees/students/${studentId}/extras`, data);
export const getExtraNames     = (year, term)            => api.get(`/fees/terms/${year}/${term}/extra-names`);
export const getPrintInvoices  = (year, term, classId)   => api.get(`/fees/terms/${year}/${term}/print-invoices`, { params: classId ? { classId } : {} });
export const printInvoicesPdf  = (year, term, data)      => api.post(`/fees/terms/${year}/${term}/print-invoices.pdf`, data, { responseType: 'blob' });
export const getInvoiceXlsx    = (year, term, classId)   => api.get(`/fees/terms/${year}/${term}/invoice.xlsx`, { params: classId ? { classId } : {}, responseType: 'blob' });
export const importInvoice     = (year, term, file, apply, matches) => {
  const fd = new FormData();
  fd.append('file', file);
  fd.append('apply', apply ? 'true' : 'false');
  if (matches) fd.append('matches', JSON.stringify(matches));
  return api.post(`/fees/terms/${year}/${term}/import`, fd, { headers: { 'Content-Type': 'multipart/form-data' } });
};
