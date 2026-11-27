import { useState } from 'react';
import { Link } from 'react-router-dom';
import { api } from '../../api';
import { Badge, Empty, ErrorAlert, Field, Spinner, fmtDate, useLoad } from '../../components/ui';
import { TYPE_LABEL } from '../../staff';
import { useAction } from './common';

/* eslint-disable @typescript-eslint/no-explicit-any */
export function Moderation() {
  const q = useLoad(() => api.get<any[]>('/api/vault/moderation/queue'));
  const [open, setOpen] = useState<any>(null);
  const [comment, setComment] = useState('');
  const a = useAction();
  if (q.loading) return <Spinner />;
  if (q.error) return <ErrorAlert error={q.error} />;
  const questions = q.data!.filter((i) => i.kind === 'QUESTION');
  const translations = q.data!.filter((i) => i.kind === 'TRANSLATION');
  const review = async (decision: string) => {
    const r = await a.run(() => api.post(`/api/vault/translations/${open.id}/review`, { decision, comment }), `Translation ${decision.toLowerCase()}d`);
    if (r) { setOpen(null); setComment(''); q.reload(); }
  };
  return (
    <>
      <h1>Moderation</h1>
      <p className="muted">Questions and translations submitted in your subjects. You never see your own work here (maker-checker).</p>
      {a.feedback}
      <div className="card"><h2>Questions ({questions.length})</h2>
        {questions.length === 0 ? <Empty title="Nothing to moderate" /> :
          <table><thead><tr><th>Question</th><th>Subject / topic</th><th>Type</th><th>Version</th><th>Author</th><th>Submitted</th><th>Status</th></tr></thead>
            <tbody>{questions.map((i) => <tr key={i.id}>
              <td><Link className="mono small" to={`/staff/questions/${i.questionId}`}>{i.questionCode}</Link></td><td>{i.subjectCode}<div className="small muted">{i.topic}</div></td>
              <td className="small">{TYPE_LABEL[i.questionType]}</td><td>v{i.versionNo}</td><td className="small">{i.author}</td><td className="small">{fmtDate(i.submittedAt)}</td>
              <td><Badge value={i.status} />{i.claimedBy && <div className="small muted">{i.claimedBy}</div>}</td></tr>)}</tbody></table>}
      </div>
      <div className="card"><h2>Translations ({translations.length})</h2>
        {translations.length === 0 ? <Empty title="No translations awaiting review" /> :
          <table><thead><tr><th>Question</th><th>Language</th><th>Translator</th><th>Submitted</th><th /></tr></thead>
            <tbody>{translations.map((i) => <tr key={i.id}>
              <td><Link className="mono small" to={`/staff/questions/${i.questionId}`}>{i.questionCode}</Link></td><td>{i.language}</td><td className="small">{i.author}</td>
              <td className="small">{fmtDate(i.submittedAt)}</td><td><button className="btn btn-sm" onClick={() => setOpen(i)}>Review</button></td></tr>)}</tbody></table>}
        {open && <TranslationReview item={open} comment={comment} setComment={setComment} onDecide={review} busy={a.busy} onClose={() => setOpen(null)} />}
      </div>
    </>
  );
}

function TranslationReview({ item, comment, setComment, onDecide, busy, onClose }: any) {
  const detail = useLoad(() => api.get<any>(`/api/vault/questions/${item.questionId}`), [item.id]);
  if (detail.loading) return <Spinner />;
  const t = detail.data.translations.find((x: any) => x.id === item.id);
  const original = detail.data.versions.find((v: any) => v.id === t?.questionVersionId);
  return (
    <div className="compare">
      <div><h3>Original ({original?.language})</h3><pre className="json">{JSON.stringify(original?.body, null, 2)}</pre></div>
      <div><h3>{t?.language} (revision {t?.revisionNo})</h3><pre className="json">{JSON.stringify(t?.body, null, 2)}</pre></div>
      <div style={{ gridColumn: '1 / -1' }}>
        <Field label="Comment" hint="Required to reject"><input value={comment} onChange={(e) => setComment(e.target.value)} /></Field>
        <div className="row"><button className="btn btn-success" disabled={busy} onClick={() => onDecide('APPROVE')}>Approve translation</button>
          <button className="btn btn-danger" disabled={busy} onClick={() => onDecide('REJECT')}>Reject</button><button className="link" onClick={onClose}>Close</button></div>
      </div>
    </div>
  );
}
