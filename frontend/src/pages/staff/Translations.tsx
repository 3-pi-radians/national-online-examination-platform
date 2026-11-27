import { useState } from 'react';
import { api } from '../../api';
import { Badge, Empty, ErrorAlert, Spinner, useLoad } from '../../components/ui';
import { TYPE_LABEL, useStaff } from '../../staff';
import { BodyEditor, BodyView } from './BodyEditor';
import { useAction } from './common';

/* eslint-disable @typescript-eslint/no-explicit-any */
export function Translations() {
  const { me } = useStaff();
  const list = useLoad(() => api.get<any[]>('/api/vault/translations/worklist'));
  const [edit, setEdit] = useState<{ item: any; language: string } | null>(null);
  if (list.loading) return <Spinner />;
  if (list.error) return <ErrorAlert error={list.error} />;
  return (
    <>
      <h1>Translations</h1>
      <p className="muted">Approved questions in your subjects ({me?.subjects.join(', ')}) and your languages ({me?.languages}).
        Answer keys of objective questions must stay identical; a moderator approves each translation.</p>
      {edit && <TranslationEditor item={edit.item} language={edit.language} onDone={() => { setEdit(null); list.reload(); }} />}
      {list.data!.length === 0 ? <Empty title="No approved questions to translate" /> : (
        <div className="card table-wrap"><table><thead><tr><th>Question</th><th>Subject / topic</th><th>Type</th><th>Languages</th></tr></thead>
          <tbody>{list.data!.map((i) => <tr key={i.questionVersionId}>
            <td className="mono small">{i.questionCode} v{i.versionNo}</td><td>{i.subjectCode}<div className="small muted">{i.topic}</div></td><td className="small">{TYPE_LABEL[i.questionType]}</td>
            <td><div className="row">{Object.entries(i.languageStatus as Record<string, string>).map(([lang, st]) => (
              <button key={lang} className="chip" onClick={() => setEdit({ item: i, language: lang })} title="Open translation">{lang} <Badge value={st} /></button>))}</div></td></tr>)}</tbody></table></div>)}
    </>
  );
}

function TranslationEditor({ item, language, onDone }: { item: any; language: string; onDone: () => void }) {
  const detail = useLoad(() => api.get<any>(`/api/vault/questions/${item.questionId}`), [item.questionVersionId, language]);
  const [body, setBody] = useState<any>(null);
  const a = useAction();
  if (detail.loading) return <Spinner />;
  const original = detail.data.versions.find((v: any) => v.id === item.questionVersionId);
  const existing = detail.data.translations.filter((t: any) => t.questionVersionId === item.questionVersionId && t.language === language).pop();
  const current = body ?? existing?.body ?? JSON.parse(JSON.stringify(original.body));
  const save = () => a.run(() => api.post<any>('/api/vault/translations', { questionVersionId: item.questionVersionId, language, body: current }), 'Draft saved');
  return (
    <div className="card">
      <div className="card-head"><h2 style={{ margin: 0 }}>{item.questionCode} → {language}</h2>{existing && <Badge value={existing.status} />}</div>
      {a.feedback}
      <div className="compare">
        <div><h3>Original ({original.language})</h3><BodyView type={original.questionType} body={original.body} /></div>
        <div><h3>{language}</h3><BodyEditor type={original.questionType} body={current} onChange={setBody} lockAnswers /></div>
      </div>
      <div className="row">
        <button className="btn btn-secondary" disabled={a.busy} onClick={save}>Save draft</button>
        <button className="btn" disabled={a.busy} onClick={async () => { const t = await save(); if (t) { const r = await a.run(() => api.post(`/api/vault/translations/${t.id}/submit`), 'Submitted for review'); if (r) onDone(); } }}>Save and submit</button>
        <button className="link" onClick={onDone}>Close</button>
      </div>
    </div>
  );
}
