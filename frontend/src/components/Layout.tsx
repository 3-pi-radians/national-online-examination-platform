import { NavLink, Outlet, useNavigate } from 'react-router-dom';
import { useAuth } from '../auth';
import { useStaff } from '../staff';
import { DevPanel } from './DevPanel';

export function Layout() {
  const { session, logout, can } = useAuth();
  const staff = useStaff();
  const navigate = useNavigate();
  const doLogout = async () => {
    const role = session?.role;
    await logout();
    navigate(role === 'ADMIN' ? '/admin/login' : role === 'STAFF' ? '/staff/login' : '/login');
  };
  return (
    <div className="app">
      <header className="topbar">
        <div className="brand" onClick={() => navigate(session?.role === 'ADMIN' ? '/admin' : session?.role === 'STAFF' ? '/staff' : session ? '/dashboard' : '/')}>
          <span className="logo">N</span>
          <div>
            <div className="brand-name">NOEP</div>
            <div className="brand-sub">One Nation, One Exam</div>
          </div>
        </div>
        <nav className="nav">
          {!session && <>
            <NavLink to="/exams">Examinations</NavLink>
            <NavLink to="/register">Register</NavLink>
            <NavLink to="/login">Login</NavLink>
          </>}
          {session?.role === 'CANDIDATE' && <>
            <NavLink to="/dashboard">Dashboard</NavLink>
            <NavLink to="/exam">Exam hall</NavLink>
            <NavLink to="/results">Results</NavLink>
            <NavLink to="/exams">Examinations</NavLink>
            <NavLink to="/applications">My Applications</NavLink>
            <NavLink to="/documents">Documents</NavLink>
            <NavLink to="/payments">Payments</NavLink>
            <NavLink to="/notifications">Notifications</NavLink>
            <NavLink to="/profile">My Profile</NavLink>
          </>}
          {session?.role === 'ADMIN' && <>
            <NavLink to="/admin" end>Overview</NavLink>
            {can('EXAM_MANAGE') && <NavLink to="/admin/exams">Examinations</NavLink>}
            {can('APPLICATION_VIEW') && <NavLink to="/admin/applications">Applications</NavLink>}
            {can('ELIGIBILITY_REVIEW') && <NavLink to="/admin/reviews">Reviews</NavLink>}
            {(can('CENTRE_MANAGE') || can('CENTRE_APPROVE')) && <NavLink to="/admin/centres">Centres</NavLink>}
            {can('ALLOCATION_MANAGE') && <NavLink to="/admin/allocation">Allocation</NavLink>}
            {(can('CBT_INVIGILATE') || can('CBT_MANAGE')) && <NavLink to="/admin/centre-ops">Centre ops</NavLink>}
            {can('CBT_MANAGE') && <NavLink to="/admin/delivery">Exam delivery</NavLink>}
            {['EVAL_MANAGE', 'EVAL_MARK', 'EVAL_MODERATE', 'CHALLENGE_REVIEW', 'GRIEVANCE_HANDLE', 'RESULT_PUBLISH', 'RESULT_VIEW'].some(can) && <NavLink to="/admin/evaluation">Evaluation</NavLink>}
            {can('PAYMENT_VIEW') && <NavLink to="/admin/payments">Payments</NavLink>}
            {can('NOTIFICATION_VIEW') && <NavLink to="/admin/notifications">Notifications</NavLink>}
            {can('AUDIT_VIEW') && <NavLink to="/admin/audit">Audit</NavLink>}
            {can('STAFF_MANAGE') && <NavLink to="/admin/staff">Staff</NavLink>}
            {can('VAULT_OVERSIGHT') && <NavLink to="/admin/vault">Paper vault</NavLink>}
          </>}
          {session?.role === 'STAFF' && <>
            <NavLink to="/staff" end>Dashboard</NavLink>
            {(staff.can('QUESTION_AUTHOR') || staff.can('QUESTION_MODERATE') || staff.can('PAPER_ASSEMBLE')) && <NavLink to="/staff/questions">Question bank</NavLink>}
            {(staff.can('QUESTION_MODERATE') || staff.can('TRANSLATION_REVIEW')) && <NavLink to="/staff/moderation">Moderation</NavLink>}
            {staff.can('TRANSLATION_AUTHOR') && <NavLink to="/staff/translations">Translations</NavLink>}
            {staff.can('EXAM_CONFIG_SYNC') && <NavLink to="/staff/exams">Exams</NavLink>}
            {staff.can('BLUEPRINT_MANAGE') && <NavLink to="/staff/blueprints">Blueprints</NavLink>}
            {(staff.can('PAPER_ASSEMBLE') || staff.can('PAPER_REVIEW')) && <NavLink to="/staff/papers">Papers</NavLink>}
            {staff.can('VAULT_MANAGE') && <NavLink to="/staff/vault">Vault</NavLink>}
            {(staff.can('RELEASE_MANAGE') || staff.can('CUSTODIAN_APPROVE')) && <NavLink to="/staff/ceremonies">Key ceremonies</NavLink>}
          </>}
        </nav>
        {session && (
          <div className="user">
            <div className="user-name">{session.name}</div>
            <div className="user-sub">{session.role === 'CANDIDATE' ? `NEID ${session.neid}` : session.role === 'STAFF' ? `Staff ${session.staffCode}` : 'Administrator'}</div>
            <button className="btn btn-sm btn-ghost" onClick={doLogout}>Logout</button>
          </div>
        )}
      </header>
      <main className="container">
        <Outlet />
      </main>
      <footer className="footer">
        National Online Examination Platform · One Nation, One Exam · CSE752-2026-05
      </footer>
      <DevPanel />
    </div>
  );
}
