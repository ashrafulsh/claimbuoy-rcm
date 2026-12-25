export const AREAS = [
  {
    label: 'Front desk',
    pages: [{ to: '/patients', label: 'Patients', permission: 'patient.read' }],
  },
  {
    label: 'Setup',
    pages: [
      { to: '/setup/providers', label: 'Providers', permission: 'reference.read' },
      { to: '/setup/payers', label: 'Payers', permission: 'reference.read' },
      { to: '/setup/contracts', label: 'Contracts', permission: 'contract.read' },
      { to: '/setup/fee-schedules', label: 'Fee schedules', permission: 'feeschedule.read' },
      { to: '/setup/codes', label: 'Code lists', permission: 'reference.read' },
      { to: '/setup/adjustment-roles', label: 'Adjustment reasons', permission: 'reference.read' },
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
