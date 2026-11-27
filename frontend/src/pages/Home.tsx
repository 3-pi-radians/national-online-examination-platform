import { Link } from 'react-router-dom';
import { useAuth } from '../auth';

export function Home() {
  const { session } = useAuth();
  return (
    <>
      <section className="hero">
        <h1>One Nation, One Exam</h1>
        <p>
          Register once with a verified national identity and receive your permanent <b>National Examination ID (NEID)</b>.
          Use it to apply for any examination conducted by authorised examination bodies – your documents come from
          DigiLocker, eligibility is checked automatically and fees are calculated for you.
        </p>
        <div className="row">
          {session?.role === 'CANDIDATE'
            ? <Link className="btn" to="/dashboard">Go to my dashboard</Link>
            : <><Link className="btn" to="/register">Register (one time)</Link><Link className="btn btn-secondary" to="/login">Log in</Link></>}
          <Link className="btn btn-secondary" to="/exams">Browse examinations</Link>
        </div>
      </section>
      <div className="grid grid-3">
        {[
          ['🪪', 'One-time verified registration', 'Aadhaar OTP authentication and DigiLocker profile – done once, never repeated at login.'],
          ['📄', 'Documents from DigiLocker', 'Marksheets and certificates are fetched with your consent; only references and key metadata are stored.'],
          ['✅', 'Transparent eligibility', 'Every rule is shown with the reason it passed or failed. Missing information goes to an officer, never auto-approved.'],
          ['💳', 'Secure payments', 'Fees are calculated on the server and confirmed only through verified payment-gateway callbacks.'],
        ].map(([icon, title, text]) => (
          <div className="card feature" key={title}>
            <div className="feature-icon">{icon}</div>
            <div><b>{title}</b><div className="muted small">{text}</div></div>
          </div>
        ))}
      </div>
      <div className="card muted small">
        Examination staff: <Link to="/staff/login">staff login</Link> or <Link to="/staff/apply">apply</Link> · Administrators: <Link to="/admin/login">administrator login</Link> · API documentation: <a href="/swagger-ui.html">Swagger UI</a>
      </div>
    </>
  );
}
