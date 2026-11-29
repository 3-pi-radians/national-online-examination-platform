import { Navigate, Route, Routes } from 'react-router-dom';
import { RequireRole } from './auth';
import { Layout } from './components/Layout';
import { Home } from './pages/Home';
import { Login } from './pages/Login';
import { Register } from './pages/Register';
import { DigiLockerReturn } from './pages/DigiLockerReturn';
import { Exams, ExamDetail } from './pages/Exams';
import { Dashboard } from './pages/Dashboard';
import { Applications } from './pages/Applications';
import { ApplicationWizard } from './pages/ApplicationWizard';
import { ApplicationReceipt, PaymentReceipt } from './pages/Receipts';
import { Documents, Notifications, Payments, ProfilePage } from './pages/CandidatePages';
import { MockDigiLockerConsent } from './pages/mock/MockDigiLockerConsent';
import { MockPayCheckout } from './pages/mock/MockPayCheckout';
import { AdminHome } from './pages/admin/AdminHome';
import { AdminExams, AdminExamEdit } from './pages/admin/AdminExams';
import { AdminApplications, AdminApplicationDetail, AdminReviews } from './pages/admin/AdminApplications';
import { AdminAudit, AdminNotifications, AdminPayments } from './pages/admin/AdminOps';
import { AdminStaff, AdminStaffDetail, AdminVault } from './pages/admin/AdminStaff';
import { AdminCentres, AdminCentreEdit } from './pages/admin/AdminCentres';
import { AdminAllocation } from './pages/admin/AdminAllocation';
import { VerifyAdmitCard } from './pages/AdmitCards';
import { ExamHall, ExamRoom } from './pages/ExamHall';
import { CentreOps, DeliveryAdmin } from './pages/admin/CentreOps';
import { Evaluation } from './pages/admin/Evaluation';
import { MyResults } from './pages/MyResults';
import { StaffApply } from './pages/staff/StaffApply';
import { StaffDashboard } from './pages/staff/StaffDashboard';
import { QuestionBank, QuestionDetail, QuestionNew } from './pages/staff/QuestionBank';
import { Moderation } from './pages/staff/Moderation';
import { Translations } from './pages/staff/Translations';
import { StaffExams } from './pages/staff/StaffExams';
import { Blueprints } from './pages/staff/Blueprints';
import { Papers, PaperDetail } from './pages/staff/Papers';
import { Vault } from './pages/staff/Vault';
import { Ceremonies } from './pages/staff/Ceremonies';

export function App() {
  const candidate = (el: JSX.Element) => <RequireRole role="CANDIDATE">{el}</RequireRole>;
  const admin = (el: JSX.Element) => <RequireRole role="ADMIN">{el}</RequireRole>;
  const staff = (el: JSX.Element) => <RequireRole role="STAFF">{el}</RequireRole>;
  return (
    <Routes>
      {/* External provider pages (DigiLocker consent screen, payment checkout) – outside the NOEP layout.
          Served by the SA4 sandbox providers; the old /mock/* paths are kept as aliases. */}
      <Route path="/digilocker/consent/:requestId" element={<MockDigiLockerConsent />} />
      <Route path="/checkout/:orderId" element={<MockPayCheckout />} />
      <Route path="/mock/digilocker/consent/:requestId" element={<MockDigiLockerConsent />} />
      <Route path="/mock/pay/:orderId" element={<MockPayCheckout />} />
      <Route element={<Layout />}>
        <Route path="/" element={<Home />} />
        <Route path="/verify-admit-card" element={<VerifyAdmitCard />} />
        <Route path="/login" element={<Login />} />
        <Route path="/admin/login" element={<Login admin />} />
        <Route path="/register" element={<Register />} />
        <Route path="/digilocker/return" element={<DigiLockerReturn />} />
        <Route path="/exams" element={<Exams />} />
        <Route path="/exams/:code" element={<ExamDetail />} />
        <Route path="/dashboard" element={candidate(<Dashboard />)} />
        <Route path="/exam" element={candidate(<ExamHall />)} />
        <Route path="/exam/:ref" element={candidate(<ExamRoom />)} />
        <Route path="/results" element={candidate(<MyResults />)} />
        <Route path="/applications" element={candidate(<Applications />)} />
        <Route path="/applications/:id" element={candidate(<ApplicationWizard />)} />
        <Route path="/applications/:id/receipt" element={candidate(<ApplicationReceipt />)} />
        <Route path="/payments/:orderRef/receipt" element={candidate(<PaymentReceipt />)} />
        <Route path="/documents" element={candidate(<Documents />)} />
        <Route path="/payments" element={candidate(<Payments />)} />
        <Route path="/notifications" element={candidate(<Notifications />)} />
        <Route path="/profile" element={candidate(<ProfilePage />)} />
        <Route path="/admin" element={admin(<AdminHome />)} />
        <Route path="/admin/exams" element={admin(<AdminExams />)} />
        <Route path="/admin/exams/new" element={admin(<AdminExamEdit />)} />
        <Route path="/admin/exams/:id" element={admin(<AdminExamEdit />)} />
        <Route path="/admin/applications" element={admin(<AdminApplications />)} />
        <Route path="/admin/applications/:id" element={admin(<AdminApplicationDetail />)} />
        <Route path="/admin/reviews" element={admin(<AdminReviews />)} />
        <Route path="/admin/payments" element={admin(<AdminPayments />)} />
        <Route path="/admin/notifications" element={admin(<AdminNotifications />)} />
        <Route path="/admin/audit" element={admin(<AdminAudit />)} />
        <Route path="/admin/staff" element={admin(<AdminStaff />)} />
        <Route path="/admin/staff/:id" element={admin(<AdminStaffDetail />)} />
        <Route path="/admin/vault" element={admin(<AdminVault />)} />
        <Route path="/admin/centres" element={admin(<AdminCentres />)} />
        <Route path="/admin/centres/new" element={admin(<AdminCentreEdit />)} />
        <Route path="/admin/centres/:id" element={admin(<AdminCentreEdit />)} />
        <Route path="/admin/allocation" element={admin(<AdminAllocation />)} />
        <Route path="/admin/centre-ops" element={admin(<CentreOps />)} />
        <Route path="/admin/delivery" element={admin(<DeliveryAdmin />)} />
        <Route path="/admin/evaluation" element={admin(<Evaluation />)} />
        <Route path="/staff/apply" element={<StaffApply />} />
        <Route path="/staff/login" element={<Login staff />} />
        <Route path="/staff" element={staff(<StaffDashboard />)} />
        <Route path="/staff/questions" element={staff(<QuestionBank />)} />
        <Route path="/staff/questions/new" element={staff(<QuestionNew />)} />
        <Route path="/staff/questions/:id" element={staff(<QuestionDetail />)} />
        <Route path="/staff/moderation" element={staff(<Moderation />)} />
        <Route path="/staff/translations" element={staff(<Translations />)} />
        <Route path="/staff/exams" element={staff(<StaffExams />)} />
        <Route path="/staff/blueprints" element={staff(<Blueprints />)} />
        <Route path="/staff/papers" element={staff(<Papers />)} />
        <Route path="/staff/papers/:id" element={staff(<PaperDetail />)} />
        <Route path="/staff/vault" element={staff(<Vault />)} />
        <Route path="/staff/ceremonies" element={staff(<Ceremonies />)} />
        <Route path="*" element={<Navigate to="/" replace />} />
      </Route>
    </Routes>
  );
}
