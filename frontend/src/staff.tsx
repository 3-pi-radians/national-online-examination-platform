import { createContext, useCallback, useContext, useEffect, useMemo, useState, type ReactNode } from 'react';
import { api } from './api';
import { useAuth } from './auth';

/** Live view of the signed-in staff member (status, roles, permissions, scopes), re-read from the server. */
export interface StaffDashboard {
  status: string; roles: string[]; permissions: string[]; subjects: string[]; examBodies: string[]; languages?: string;
  myQuestions?: Record<string, number>; moderationQueue?: { questions: number; translations: number };
  papers?: Record<string, number>; examsReceived?: number; pendingCeremonies?: number;
}

interface StaffState { me: StaffDashboard | null; can: (p: string) => boolean; reload: () => Promise<void> }

const Ctx = createContext<StaffState>({ me: null, can: () => false, reload: async () => {} });

export function StaffProvider({ children }: { children: ReactNode }) {
  const { session } = useAuth();
  const [me, setMe] = useState<StaffDashboard | null>(null);
  const reload = useCallback(async () => {
    if (session?.role !== 'STAFF') { setMe(null); return; }
    try { setMe(await api.get<StaffDashboard>('/api/staff/me/dashboard')); } catch { /* handled by the 401 handler */ }
  }, [session?.role, session?.token]);
  useEffect(() => { reload(); }, [reload]);
  const value = useMemo<StaffState>(() => ({
    me, reload,
    can: (p: string) => !!me && me.status === 'APPROVED' && me.permissions.includes(p),
  }), [me, reload]);
  return <Ctx.Provider value={value}>{children}</Ctx.Provider>;
}

export const useStaff = () => useContext(Ctx);

export const ROLE_LABEL: Record<string, string> = {
  EXAM_BODY_ADMIN: 'Exam-body administrator', QUESTION_SETTER: 'Question setter', MODERATOR: 'Moderator',
  TRANSLATOR: 'Translator', PAPER_REVIEWER: 'Paper reviewer', KEY_CUSTODIAN: 'Key custodian',
};

export const TYPE_LABEL: Record<string, string> = {
  SINGLE_CORRECT: 'MCQ – single correct', MULTIPLE_CORRECT: 'MCQ – multiple correct', TRUE_FALSE: 'True / False',
  FILL_BLANK: 'Fill in the blank', NUMERICAL: 'Numerical answer', MATCHING: 'Matching', ASSERTION_REASON: 'Assertion & reason',
  SHORT_ANSWER: 'Short answer', LONG_ANSWER: 'Long answer',
};
