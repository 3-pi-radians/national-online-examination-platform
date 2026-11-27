import { Link } from 'react-router-dom';
import { fmtDate } from './ui';
import type { Exam } from '../types';

export const QUAL: Record<string, string> = { CLASS_10: 'Class 10', CLASS_12: 'Class 12', GRADUATION: 'Graduation', POST_GRADUATION: 'Post-graduation' };

export const shortRupees = (paise: number) => (paise === 0 ? 'Free' : '₹' + (paise / 100).toLocaleString('en-IN', { maximumFractionDigits: 2 }));

export function lowestFee(e: Exam) {
  return Math.min(e.baseFeePaise, ...e.feeRules.map((f) => (f.adjustmentType === 'WAIVE' ? 0 : f.adjustmentType === 'FIXED_FEE' ? f.adjustmentValue : Math.round(e.baseFeePaise * (100 - f.adjustmentValue) / 100))));
}

export function feeRange(e: Exam) {
  const fee = lowestFee(e);
  return fee === e.baseFeePaise ? shortRupees(fee) : `${shortRupees(fee)} – ${shortRupees(e.baseFeePaise)}`;
}

export function deadline(e: Exam) {
  const days = Math.ceil((new Date(e.applicationCloseAt).getTime() - Date.now()) / 86_400_000);
  if (!e.applicationOpen) return { text: 'Closed', tone: 'grey' };
  if (days <= 1) return { text: 'Closes today', tone: 'red' };
  return { text: `${days} days left`, tone: days <= 14 ? 'amber' : 'green' };
}

export function ExamCard({ e }: { e: Exam }) {
  const d = deadline(e);
  return (
    <article className={`card exam-card ${e.applicationOpen ? '' : 'exam-closed'}`}>
      <header className="exam-card-top">
        <span className="exam-body">{e.examBodyName}</span>
        <span className={`badge badge-${d.tone}`}>{d.text}</span>
      </header>
      <h3>{e.name}</h3>
      <span className="exam-code mono">{e.code}</span>
      <p className="exam-elig">{e.eligibilitySummary}</p>
      <dl className="exam-facts">
        <div><dt>Apply by</dt><dd>{fmtDate(e.applicationCloseAt, false)}</dd></div>
        <div><dt>Fee</dt><dd>{feeRange(e)}</dd></div>
        <div><dt>Languages</dt><dd>{e.languages.length}</dd></div>
        <div><dt>Cities</dt><dd>{e.cities.length}</dd></div>
      </dl>
      <footer className="exam-card-foot">
        <span className="muted small">Min. {QUAL[e.requiredQualification] ?? e.requiredQualification}{e.maxPapers > 0 && e.papers?.length ? ` · ${e.papers.length} papers` : ''}</span>
        <Link className={`btn btn-sm ${e.applicationOpen ? '' : 'btn-secondary'}`} to={`/exams/${e.code}`}>{e.applicationOpen ? 'View & apply' : 'View details'} →</Link>
      </footer>
    </article>
  );
}
