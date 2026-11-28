import { useEffect, useState } from 'react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import { api } from '../../api';
import { useAuth } from '../../auth';
import { Badge, Empty, ErrorAlert, Field, Spinner, fmtDate, useLoad } from '../../components/ui';
import { useAction } from '../staff/common';

/* eslint-disable @typescript-eslint/no-explicit-any */
const STATUSES = ['', 'PENDING_APPROVAL', 'ACTIVE', 'SUSPENDED', 'REJECTED'];
const label = (s: string) => (s ? s.replace('_', ' ').toLowerCase() : 'all');

export function AdminCentres() {
  const { can } = useAuth();
  const [status, setStatus] = useState('');
  const [q, setQ] = useState('');
  const list = useLoad(() => api.get<any[]>('/api/admin/centres'));
  const rows = (list.data ?? []).filter((c) => (!status || c.status === status)
    && (!q || `${c.centreCode} ${c.name} ${c.city}`.toLowerCase().includes(q.toLowerCase())));
  const total = (list.data ?? []).filter((c) => c.status === 'ACTIVE').reduce((n, c) => n + c.capacityPerShift, 0);
  return (
    <>
      <div className="card-head">
        <div><h1>Examination centres</h1>
          <p className="muted">Centres and their computer labs. Only <b>active</b> centres receive candidates; a new centre waits for approval.</p></div>
        {can('CENTRE_MANAGE') && <Link className="btn" to="/admin/centres/new">Register centre</Link>}
      </div>
      <div className="stat-row">
        <div className="stat-tile"><span className="stat-num">{(list.data ?? []).length}</span><span className="stat-txt">Centres</span></div>
        <div className="stat-tile tone-green"><span className="stat-num">{(list.data ?? []).filter((c) => c.status === 'ACTIVE').length}</span><span className="stat-txt">Active</span></div>
        <div className="stat-tile tone-amber"><span className="stat-num">{(list.data ?? []).filter((c) => c.status === 'PENDING_APPROVAL').length}</span><span className="stat-txt">Awaiting approval</span></div>
        <div className="stat-tile tone-blue"><span className="stat-num">{total}</span><span className="stat-txt">Seats per shift</span></div>
      </div>
      <div className="toolbar">
        <div className="segmented">{STATUSES.map((s) => <button key={s} className={status === s ? 'on' : ''} onClick={() => setStatus(s)}>{label(s)}</button>)}</div>
        <input className="search" type="search" placeholder="Search code, name or city" aria-label="Search centres" value={q} onChange={(e) => setQ(e.target.value)} />
      </div>
      {list.loading ? <Spinner /> : list.error ? <ErrorAlert error={list.error} /> : rows.length === 0 ? <Empty title="No centres" /> : (
        <div className="card table-wrap"><table><thead><tr><th>Centre</th><th>City</th><th>Labs</th><th>Seats / shift</th><th>Status</th></tr></thead>
          <tbody>{rows.map((c) => <tr key={c.id}>
            <td><Link to={`/admin/centres/${c.id}`}><b>{c.name}</b></Link><div className="small muted mono">{c.centreCode}</div></td>
            <td>{c.city}<div className="small muted">{c.state}</div></td>
            <td className="small">{c.labs.filter((l: any) => l.active).map((l: any) => `${l.labCode} (${l.seats})`).join(', ')}</td>
            <td><b>{c.capacityPerShift}</b></td><td><Badge value={c.status} /></td></tr>)}</tbody></table></div>)}
    </>
  );
}

const blank = { centreCode: '', name: '', address: '', city: '', state: '', pinCode: '', contactPerson: '', contactPhone: '', contactEmail: '', labs: [{ labCode: 'LAB-A', seats: 30, active: true }] };

export function AdminCentreEdit() {
  const { id } = useParams();
  const isNew = !id || id === 'new';
  const navigate = useNavigate();
  const { can } = useAuth();
  const [c, setC] = useState<any>(isNew ? blank : null);
  const [remarks, setRemarks] = useState('');
  const history = useLoad(() => (isNew ? Promise.resolve([]) : api.get<any[]>(`/api/admin/centres/${id}/allocations`)), [id]);
  const a = useAction();
  useEffect(() => { if (!isNew) api.get<any>(`/api/admin/centres/${id}`).then(setC).catch(a.setError); }, [id]);
  if (!c) return a.error ? <ErrorAlert error={a.error} /> : <Spinner />;

  const set = (k: string, v: any) => setC({ ...c, [k]: v });
  const setLab = (i: number, k: string, v: any) => set('labs', c.labs.map((l: any, j: number) => (j === i ? { ...l, [k]: v } : l)));
  const capacity = c.labs.filter((l: any) => l.active).reduce((n: number, l: any) => n + (Number(l.seats) || 0), 0);
  const editable = can('CENTRE_MANAGE');
  const save = async () => {
    const body = { ...c, labs: c.labs.map((l: any) => ({ id: l.id, labCode: l.labCode, seats: Number(l.seats), active: l.active })) };
    const r = await a.run(() => (isNew ? api.post<any>('/api/admin/centres', body) : api.put<any>(`/api/admin/centres/${id}`, body)),
      isNew ? 'Centre registered – it now awaits approval' : 'Centre updated');
    if (r) { setC(r); if (isNew) navigate(`/admin/centres/${r.id}`, { replace: true }); }
  };
  const decide = async (action: string, msg: string) => {
    const r = await a.run(() => api.post<any>(`/api/admin/centres/${id}/${action}`, { remarks }), msg);
    if (r) { setC(r); setRemarks(''); }
  };

  return (
    <>
      <Link to="/admin/centres" className="small">← Centres</Link>
      <div className="card-head">
        <div><h1>{isNew ? 'Register examination centre' : c.name}</h1>{!isNew && <div className="muted mono">{c.centreCode} · {c.city}</div>}</div>
        {!isNew && <Badge value={c.status} />}
      </div>
      {a.feedback}
      <div className="grid grid-2">
        <div className="card"><h2>Centre details</h2>
          <fieldset disabled={!editable} style={{ border: 0, padding: 0, margin: 0 }}>
            <div className="grid grid-2">
              <Field label="Centre code" hint="Capital letters, digits and hyphens, e.g. DEL-003"><input value={c.centreCode} disabled={!isNew} onChange={(e) => set('centreCode', e.target.value.toUpperCase())} /></Field>
              <Field label="Name"><input value={c.name} onChange={(e) => set('name', e.target.value)} /></Field>
            </div>
            <Field label="Address"><input value={c.address} onChange={(e) => set('address', e.target.value)} /></Field>
            <div className="grid grid-3">
              <Field label="City" hint="Must match the examination city name"><input value={c.city} onChange={(e) => set('city', e.target.value)} /></Field>
              <Field label="State"><input value={c.state} onChange={(e) => set('state', e.target.value)} /></Field>
              <Field label="PIN code"><input value={c.pinCode} inputMode="numeric" maxLength={6} onChange={(e) => set('pinCode', e.target.value.replace(/\D/g, ''))} /></Field>
            </div>
            <div className="grid grid-3">
              <Field label="Contact person"><input value={c.contactPerson ?? ''} onChange={(e) => set('contactPerson', e.target.value)} /></Field>
              <Field label="Phone"><input value={c.contactPhone ?? ''} inputMode="numeric" maxLength={10} onChange={(e) => set('contactPhone', e.target.value.replace(/\D/g, ''))} /></Field>
              <Field label="E-mail"><input value={c.contactEmail ?? ''} onChange={(e) => set('contactEmail', e.target.value)} /></Field>
            </div>
            <h3>Labs <span className="muted small">· {capacity} seats per shift</span></h3>
            <table><thead><tr><th>Lab code</th><th>Seats</th><th>In use</th><th /></tr></thead>
              <tbody>{c.labs.map((l: any, i: number) => <tr key={i}>
                <td><input value={l.labCode} aria-label="Lab code" onChange={(e) => setLab(i, 'labCode', e.target.value.toUpperCase())} /></td>
                <td><input type="number" min={1} max={1000} value={l.seats} aria-label="Seats" onChange={(e) => setLab(i, 'seats', e.target.value)} style={{ width: '6rem' }} /></td>
                <td><input type="checkbox" checked={l.active} aria-label="Lab active" onChange={(e) => setLab(i, 'active', e.target.checked)} /></td>
                <td>{!l.id && <button className="link" onClick={() => set('labs', c.labs.filter((_: any, j: number) => j !== i))}>Remove</button>}</td></tr>)}</tbody></table>
            <div className="row" style={{ marginTop: '.75rem' }}>
              <button className="btn btn-secondary" onClick={() => set('labs', [...c.labs, { labCode: `LAB-${String.fromCharCode(65 + c.labs.length)}`, seats: 30, active: true }])}>+ Add lab</button>
              <button className="btn" disabled={a.busy} onClick={save}>{isNew ? 'Register centre' : 'Save changes'}</button>
            </div>
          </fieldset>
        </div>
        {!isNew && <div className="card"><h2>Approval</h2>
          <dl className="kv small">
            <dt>Status</dt><dd><Badge value={c.status} /></dd>
            <dt>Registered by</dt><dd>{c.createdBy} · {fmtDate(c.createdAt)}</dd>
            {c.remarks && <><dt>Remarks</dt><dd>{c.remarks}</dd></>}
          </dl>
          {can('CENTRE_APPROVE') ? <>
            <Field label="Remarks / reason" hint="Required to reject or suspend"><input value={remarks} onChange={(e) => setRemarks(e.target.value)} /></Field>
            <div className="row">
              {c.status === 'PENDING_APPROVAL' && <><button className="btn btn-success" disabled={a.busy} onClick={() => decide('approve', 'Centre approved and active')}>Approve</button>
                <button className="btn btn-danger" disabled={a.busy} onClick={() => decide('reject', 'Centre rejected')}>Reject</button></>}
              {c.status === 'ACTIVE' && <button className="btn btn-danger" disabled={a.busy} onClick={() => decide('suspend', 'Centre suspended')}>Suspend</button>}
              {c.status === 'SUSPENDED' && <button className="btn btn-success" disabled={a.busy} onClick={() => decide('activate', 'Centre re-activated')}>Re-activate</button>}
            </div>
          </> : <p className="muted small">A super administrator approves, suspends or re-activates centres.</p>}
          <h3>Allotted candidates</h3>
          {history.loading ? <Spinner /> : (history.data ?? []).filter((h: any) => h.status === 'ACTIVE').length === 0 ? <p className="muted small">None yet.</p>
            : <p className="small"><b>{(history.data ?? []).filter((h: any) => h.status === 'ACTIVE').length}</b> active allocations. Manage them under <Link to="/admin/allocation">Centre allocation</Link>.</p>}
        </div>}
      </div>
    </>
  );
}
