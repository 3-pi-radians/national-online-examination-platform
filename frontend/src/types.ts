export interface ApiErrorBody {
  status: number;
  code: string;
  message: string;
  details?: Record<string, unknown>;
  requestId?: string;
}

export interface LoginResult {
  token: string;
  expiresAt: string;
  idleTimeoutMinutes: number;
  role: 'CANDIDATE' | 'ADMIN' | 'STAFF';
  name: string;
  neid?: string;
  permissions: string[];
}

export interface City { id: number; cityName: string; stateName: string; active?: boolean }
export interface ExamDoc { docType: string; mandatory: boolean; label?: string }
export interface FeeRuleDto {
  ruleCode: string; description: string; conditionType: string; conditionValue: string;
  adjustmentType: string; adjustmentValue: number;
}

export interface Exam {
  id: number; code: string; name: string; description?: string; examBodyCode: string; examBodyName: string;
  seriesCode: string; eligibilitySummary?: string; requiredQualification: string; instructions?: string;
  applicationOpenAt: string; applicationCloseAt: string; applicationOpen: boolean; published: boolean;
  allowMultipleApplications: boolean; baseFeePaise: number; baseFee: string; languages: string[];
  cities: City[]; requiredDocuments: ExamDoc[]; feeRules: FeeRuleDto[]; activeRuleVersion?: number;
  maxPapers: number; feePerPaper: boolean; papers: Paper[];
}

export interface Paper { code: string; name: string; stream?: string; active: boolean }

export interface PaperSelection {
  maxPapers: number; feePerPaper: boolean; locked: boolean;
  available: { code: string; name: string; stream?: string }[];
  selected: { priority: number; code: string; name: string; stillValid: boolean }[];
}

export interface RegistrationSession {
  registrationId: string; status: string; maskedMobile: string; maskedEmail: string; maskedIdentityRef?: string;
  verificationRef?: string; expiresAt: string; devHint?: string; otpExpiresAt?: string; failureReason?: string;
  profile?: { name: string; dateOfBirth: string; gender: string; maskedIdentityRef: string; source: string };
}

export interface DocumentView {
  id: number; docType: string; docLabel: string; documentRef: string; issuer: string; nameOnDocument: string;
  qualification?: string; passingYear?: number; percentage?: number; issueDate?: string;
  verificationStatus: string; nameMatchesProfile: boolean; fetchedAt: string;
}

export interface RuleResult { ruleType: string; description: string; outcome: string; detail: string }

export interface Transaction {
  providerPaymentId: string; method?: string; status: string; amountPaise: number; failureReason?: string;
  source: string; eventAt: string;
}

export interface Order {
  orderRef: string; applicationId: number; provider: string; providerOrderId?: string; checkoutUrl?: string;
  amountPaise: number; amount: string; currency: string; status: string; attemptNo: number; failureReason?: string;
  receiptNumber?: string; createdAt: string; paidAt?: string; transactions: Transaction[]; examName?: string;
}

export interface ApplicationSummary {
  id: number; applicationNumber?: string; examId: number; examCode: string; examName: string; examBodyName: string;
  status: string; eligibilityStatus?: string; paymentStatus: string; createdAt: string; submittedAt?: string; nextStep: string;
}

export interface ApplicationDetail {
  id: number; applicationNumber?: string; neid: string; candidateName: string;
  exam: { id: number; code: string; name: string; examBodyName: string; applicationCloseAt: string; applicationOpen: boolean; languages: string[] };
  status: string; eligibilityStatus?: string; paymentStatus: string; declaredQualification?: string; examLanguage?: string;
  documentsFetchedAt?: string; documents: DocumentView[];
  requiredDocuments: { docType: string; label: string; mandatory: boolean; status: string }[];
  eligibility?: { outcome: string; ruleVersionNo: number; evaluatedAt: string; results: RuleResult[]; reasons: string[];
    reviewStatus?: string; reviewNote?: string; reviewedAt?: string };
  cityPreferences: { priority: number; cityId: number; cityName: string; stateName: string; stillValid: boolean }[];
  availableCities: City[];
  papers: PaperSelection;
  fee?: { baseFeePaise: number; baseFee: string; discountPaise: number; discount: string; finalFeePaise: number; finalFee: string;
    appliedRule?: string; appliedRuleDescription?: string; matchedRules: { ruleCode: string; description: string; resultingFeePaise: number }[];
    assessedAt: string; zeroFee: boolean; papers?: number; perPaperFeePaise?: number };
  payments: Order[]; createdAt: string; submittedAt?: string; nextStep: string; submissionBlockers: string[];
}

export interface Profile {
  neid: string; fullName: string; dateOfBirth: string; gender: string; category: string; pwd: boolean; email: string;
  mobile: string; maskedIdentityRef: string; identityVerified: boolean; profileSource: string; registeredAt: string;
  verificationHistory: { provider: string; method: string; status: string; verificationRef: string; at: string }[];
}

export interface Consent { consentRef: string; consentType: string; purpose: string; provider: string; granted: boolean; recordedAt: string; applicationId?: number }
export interface NotificationItem { id: number; channel: string; templateCode: string; recipient: string; subject?: string; body: string; status: string; attempts: number; createdAt: string; sentAt?: string }
export interface AuditEvent { id: number; occurredAt: string; actorType: string; actorId?: string; action: string; entityType?: string; entityId?: string; details?: string; clientIp?: string; hash: string }
export interface Receipt { receiptNumber: string; orderRef: string; providerPaymentId: string; method: string; amountPaise: number; amount: string; paidAt: string; candidateName: string; neid: string; examName: string; applicationId: number }
