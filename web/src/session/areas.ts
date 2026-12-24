export const AREAS = [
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
