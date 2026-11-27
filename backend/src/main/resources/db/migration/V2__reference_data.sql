-- Reference data required in every environment (roles, permissions, notification templates).
-- Demo data (exams, admin accounts, sample candidates) is loaded by DemoDataSeeder only when
-- noep.seed.enabled=true.

INSERT INTO admin_role (name) VALUES ('SUPER_ADMIN'), ('EXAM_ADMIN'), ('REVIEWER'), ('FINANCE');

INSERT INTO admin_permission (name) VALUES
 ('EXAM_MANAGE'), ('APPLICATION_VIEW'), ('ELIGIBILITY_REVIEW'),
 ('PAYMENT_VIEW'), ('PAYMENT_REFUND'), ('AUDIT_VIEW'), ('NOTIFICATION_VIEW');

-- SUPER_ADMIN: everything
INSERT INTO admin_role_permission (role_id, permission_id)
SELECT r.id, p.id FROM admin_role r, admin_permission p WHERE r.name = 'SUPER_ADMIN';

INSERT INTO admin_role_permission (role_id, permission_id)
SELECT r.id, p.id FROM admin_role r, admin_permission p
WHERE r.name = 'EXAM_ADMIN' AND p.name IN ('EXAM_MANAGE', 'APPLICATION_VIEW');

INSERT INTO admin_role_permission (role_id, permission_id)
SELECT r.id, p.id FROM admin_role r, admin_permission p
WHERE r.name = 'REVIEWER' AND p.name IN ('APPLICATION_VIEW', 'ELIGIBILITY_REVIEW');

INSERT INTO admin_role_permission (role_id, permission_id)
SELECT r.id, p.id FROM admin_role r, admin_permission p
WHERE r.name = 'FINANCE' AND p.name IN ('APPLICATION_VIEW', 'PAYMENT_VIEW', 'PAYMENT_REFUND');

INSERT INTO notification_template (code, channel, subject, body) VALUES
 ('IDENTITY_VERIFIED', 'SMS', NULL,
  'NOEP: Your identity was verified successfully (ref {{verificationRef}}). Complete your registration to receive your NEID.'),
 ('REGISTRATION_CONFIRMED', 'EMAIL', 'NOEP registration successful',
  'Dear {{name}}, your one-time registration on the National Online Examination Platform is complete. Your National Examination ID (NEID) is {{neid}}. Use it for every examination you apply to.'),
 ('NEID_GENERATED', 'SMS', NULL,
  'NOEP: Registration complete. Your permanent NEID is {{neid}}. Do not share your password with anyone.'),
 ('APPLICATION_SUBMITTED', 'EMAIL', 'Application {{applicationNumber}} submitted',
  'Dear {{name}}, your application {{applicationNumber}} for {{examName}} has been submitted on {{submittedAt}}. NEID: {{neid}}.'),
 ('APPLICATION_SUBMITTED', 'SMS', NULL,
  'NOEP: Application {{applicationNumber}} for {{examName}} submitted successfully.'),
 ('PAYMENT_SUCCESS', 'SMS', NULL,
  'NOEP: Payment of Rs {{amount}} received for {{examName}}. Receipt {{receiptNumber}}.'),
 ('PAYMENT_RECEIPT', 'EMAIL', 'Payment receipt {{receiptNumber}}',
  'Dear {{name}}, we received Rs {{amount}} for {{examName}} (order {{orderRef}}, method {{method}}). Receipt number: {{receiptNumber}}.'),
 ('PAYMENT_FAILED', 'SMS', NULL,
  'NOEP: Payment for {{examName}} was not successful ({{reason}}). You can retry from your dashboard.'),
 ('APPLICATION_STATUS', 'EMAIL', 'Update on your application for {{examName}}',
  'Dear {{name}}, the status of your application for {{examName}} is now {{status}}. {{note}}'),
 ('PAYMENT_REFUNDED', 'EMAIL', 'Refund initiated for {{examName}}',
  'Dear {{name}}, a refund of Rs {{amount}} (ref {{refundRef}}) has been processed for order {{orderRef}}.');
