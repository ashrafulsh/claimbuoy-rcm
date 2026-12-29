export const AREAS = [
  {
    label: 'Front desk',
    pages: [
      { to: '/patients', label: 'Patients', permission: 'patient.read' },
      { to: '/eligibility', label: 'Eligibility', permission: 'eligibility.read' },
      { to: '/prior-auths', label: 'Prior authorizations', permission: 'priorauth.read' },
    ],
  },
  {
    label: 'Charges',
    pages: [
      { to: '/encounters', label: 'Visits', permission: 'encounter.read' },
      { to: '/scrub', label: 'Claim check', permission: 'scrub.finding.read' },
    ],
  },
  {
    label: 'Claims',
    pages: [{ to: '/claims', label: 'Claims', permission: 'claim.read' }],
  },
  {
    label: 'Payments',
    pages: [
      { to: '/remits', label: 'Payments of payers', permission: 'remittance.read' },
      { to: '/posting/exceptions', label: 'Payments that wait', permission: 'posting.read' },
      { to: '/posting/deposits', label: 'Deposits', permission: 'posting.read' },
      { to: '/posting/provider-level', label: 'Provider level', permission: 'posting.read' },
      { to: '/posting/tasks', label: 'Tasks about money', permission: 'posting.read' },
      { to: '/approvals', label: 'Approvals', permission: 'unpost.read' },
    ],
  },
  {
    label: 'Ledger',
    pages: [
      { to: '/ledger/entries', label: 'Journal', permission: 'posting.read' },
      { to: '/ledger/periods', label: 'Months', permission: 'period.read' },
    ],
  },
  {
    label: 'Partner exchange',
    pages: [{ to: '/edi/files', label: 'Files', permission: 'edi.file.read' }],
  },
  {
    label: 'Setup',
    pages: [
      { to: '/setup/providers', label: 'Providers', permission: 'reference.read' },
      { to: '/setup/payers', label: 'Payers', permission: 'reference.read' },
      { to: '/setup/contracts', label: 'Contracts', permission: 'contract.read' },
      { to: '/setup/fee-schedules', label: 'Fee schedules', permission: 'feeschedule.read' },
      { to: '/setup/rules', label: 'Claim rules', permission: 'scrub.rule.read' },
      { to: '/setup/codes', label: 'Code lists', permission: 'reference.read' },
      { to: '/setup/adjustment-roles', label: 'Adjustment reasons', permission: 'reference.read' },
      { to: '/setup/partners', label: 'Partners', permission: 'edi.partner.read' },
    ],
  },
  {
    label: 'Administration',
    pages: [
      { to: '/admin/users', label: 'Users', permission: 'user.read' },
      { to: '/admin/practices', label: 'Practices', permission: 'practice.read' },
    ],
  },
  {
    label: 'Platform',
    pages: [
      { to: '/system-check', label: 'System check', permission: 'platform.queue.read' },
      { to: '/platform/dead-letters', label: 'Dead letters', permission: 'platform.queue.read' },
    ],
  },
]
