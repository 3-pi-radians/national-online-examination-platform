import { useEffect, useState } from 'react';
import { api } from '../api';
import { fmtDate } from './ui';

interface Outbox { id: string; channel: string; recipient: string; subject?: string; body: string; delivered: boolean; at: string }

/** Development-only panel showing messages "sent" by the mock SMS/e-mail providers. */
export function DevPanel() {
  const [enabled, setEnabled] = useState(false);
  const [open, setOpen] = useState(false);
  const [items, setItems] = useState<Outbox[]>([]);

  useEffect(() => {
    api.get<{ mockProviders: boolean }>('/mock-gateway/info').then((i) => setEnabled(!!i.mockProviders)).catch(() => setEnabled(false));
  }, []);

  useEffect(() => {
    if (!open) return;
    const load = () => api.get<Outbox[]>('/mock-gateway/notifications/outbox?limit=40').then(setItems).catch(() => {});
    load();
    const t = setInterval(load, 3000);
    return () => clearInterval(t);
  }, [open]);

  if (!enabled) return null;
  return (
    <div className={`devpanel ${open ? 'open' : ''}`}>
      <button className="devpanel-toggle" aria-label={open ? 'Close SMS / e-mail inbox' : 'Open SMS / e-mail inbox'} onClick={() => setOpen(!open)}>{open ? 'Close' : '✉ Inbox'}</button>
      {open && (
        <div className="devpanel-body">
          <div className="devpanel-head">SMS and e-mail messages sent by NOEP</div>
          {items.length === 0 && <div className="muted small">No messages yet.</div>}
          {items.map((m) => (
            <div key={m.id} className={`outbox ${m.delivered ? '' : 'outbox-failed'}`}>
              <div className="outbox-meta">
                <b>{m.channel}</b> → {m.recipient} · {fmtDate(m.at)} {m.delivered ? '' : '· DELIVERY FAILED'}
              </div>
              {m.subject && <div className="outbox-subject">{m.subject}</div>}
              <div className="outbox-body">{m.body}</div>
            </div>
          ))}
        </div>
      )}
    </div>
  );
}
