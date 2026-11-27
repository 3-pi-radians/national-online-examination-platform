import { api } from '../../api';
import { Badge, ErrorAlert, Spinner, fmtDate, useLoad } from '../../components/ui';
import { useAction } from './common';

/* eslint-disable @typescript-eslint/no-explicit-any */
export function Vault() {
  const keys = useLoad(() => api.get<any>('/api/vault/keys'));
  const a = useAction();
  if (keys.loading) return <Spinner />;
  if (keys.error) return <ErrorAlert error={keys.error} />;
  const k = keys.data;
  const rotate = async (alias: string) => {
    if (!confirm(`Rotate master key "${alias}"? Every data key will be re-wrapped; ciphertext is unchanged.`)) return;
    const r = await a.run(() => api.post<any>(`/api/vault/keys/${alias}/rotate`));
    if (r) { a.setMsg(`${alias} rotated to version ${r.newVersion}; ${r.rewrapped} key(s) re-wrapped`); keys.reload(); }
  };
  const aliases = Array.from(new Set(k.masterKeys.map((m: any) => m.alias))) as string[];
  return (
    <>
      <h1>Secure vault – keys</h1>
      <p className="muted">Provider: <b>{k.provider}</b>. Master keys never leave the provider; SA2 stores only wrapped data keys (envelope encryption).
        Papers, answer keys and custodian shares use separate master keys.</p>
      {a.feedback}
      <div className="grid grid-3">{aliases.map((alias) => {
        const versions = k.masterKeys.filter((m: any) => m.alias === alias);
        return (
          <div className="card" key={alias}>
            <div className="card-head"><b className="mono">{alias}</b><button className="btn btn-sm btn-secondary" disabled={a.busy} onClick={() => rotate(alias)}>Rotate</button></div>
            <table><tbody>{versions.map((m: any) => <tr key={m.keyVersion}><td>v{m.keyVersion}</td><td><Badge value={m.status} /></td><td className="small">{fmtDate(m.createdAt)}</td></tr>)}</tbody></table>
          </div>);
      })}</div>
      <div className="card table-wrap"><h2>Data keys ({k.dataKeys.length})</h2>
        <table><thead><tr><th>Key reference</th><th>Purpose</th><th>Master key</th><th>Status</th><th>Created</th><th>Re-wrapped</th></tr></thead>
          <tbody>{k.dataKeys.slice(0, 60).map((d: any) => <tr key={d.keyRef}><td className="mono small">{d.keyRef}</td><td className="small">{d.purpose}</td>
            <td className="small">{d.kmsAlias} v{d.kmsKeyVersion}</td><td><Badge value={d.status} /></td><td className="small">{fmtDate(d.createdAt)}</td><td className="small">{fmtDate(d.rewrappedAt)}</td></tr>)}</tbody></table></div>
    </>
  );
}
