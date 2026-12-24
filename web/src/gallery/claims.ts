import type { Column, Filter, StateMap } from '../ui'

export interface Claim {
  id: string
  patient: string
  payer: string
  visit: string
  state: string
  changed: string
  charged: number
  allowed: number | null
  paid: number | null
}

export const CHANGED_AT = '2026-12-01T13:05:00Z'

export const CLAIM_STATES: StateMap = {
  scrubbed: { word: 'ready to send', tone: 'quiet' },
  sent: { word: 'sent', tone: 'waiting' },
  paid: { word: 'paid', tone: 'good' },
  repair: { word: 'needs repair', tone: 'attention' },
  late: { word: '4 days left', tone: 'late' },
  rejected: { word: 'rejected', tone: 'danger' },
}

function claim(serial: number, patient: string, payer: string, charged: number, state: string, paid: number | null = null): Claim {
  const day = String(1 + ((serial * 7) % 28)).padStart(2, '0')
  return {
    id: `CB-2026-${String(serial).padStart(6, '0')}`,
    patient,
    payer,
    visit: `2026-11-${day}`,
    state,
    changed: CHANGED_AT,
    charged,
    allowed: paid === null ? null : Math.round(charged * 0.8),
    paid,
  }
}

export const CLAIMS: Claim[] = [
  claim(4101, 'Rosalind Achterberg', 'Lakeshore Mutual', 41850, 'late'),
  claim(4102, 'Tobias Nkemelu', 'Prairie Health Plan', 999999999999999, 'sent'),
  claim(4103, 'نورة السالمي', 'Lakeshore Mutual', 120410, 'repair'),
  claim(4104, 'กนกวรรณ ศรีสุข', 'Copper State Benefit Fund', 800, 'sent'),
  claim(4105, `Wolfeschlegel${'steinhausen'.repeat(16)}`, 'Prairie Health Plan', -1840, 'paid', -1472),
  claim(4106, '<img src=x onerror=alert(1)>', 'Copper State Benefit Fund', -0, 'scrubbed'),
  claim(4107, 'Zoë Đặng', 'Lakeshore Mutual', 11111, 'rejected'),
  claim(4108, 'Ines Quintanilha', 'A payer with a very long name that no column can hold in one line', 88888, 'SOMETHING_NEW'),
]

const PATIENTS = ['Rosalind Achterberg', 'Tobias Nkemelu', 'Zoë Đặng', 'Ines Quintanilha', 'Hollis Brandvold', 'Marguerite Oyelaran', 'Desmond Pakulski']
const PAYERS = ['Lakeshore Mutual', 'Prairie Health Plan', 'Copper State Benefit Fund']
const TURNS = ['sent', 'paid', 'sent', 'scrubbed', 'paid', 'repair', 'sent', 'late', 'paid', 'sent', 'rejected']

function pick(from: string[], serial: number) {
  return from[serial % from.length] ?? ''
}

export const MANY_CLAIMS: Claim[] = Array.from({ length: 10_000 }, (_, serial) => {
  const charged = 4200 + ((serial * 48271) % 96000)
  const state = pick(TURNS, serial)
  return claim(serial + 5001, pick(PATIENTS, serial), pick(PAYERS, serial * 2 + Math.floor(serial / 5)), charged, state, state === 'paid' ? Math.round(charged * 0.64) : null)
})

const ID: Column<Claim> = { name: 'id', title: 'Claim', type: 'id', value: (row) => row.id }
const PATIENT: Column<Claim> = { name: 'patient', title: 'Patient', type: 'text', value: (row) => row.patient, sortable: true }
const PAYER: Column<Claim> = { name: 'payer', title: 'Payer', type: 'text', width: 210, value: (row) => row.payer, optional: true }
const VISIT: Column<Claim> = { name: 'visit', title: 'Visit', type: 'time', width: 120, value: (row) => row.visit, sortable: true }
const STATE: Column<Claim> = { name: 'state', title: 'State', type: 'state', value: (row) => row.state, states: CLAIM_STATES }
const CHANGED: Column<Claim> = { name: 'changed', title: 'Last change', type: 'time', value: (row) => row.changed, optional: true }
const CHARGED: Column<Claim> = { name: 'charged', title: 'Charged', type: 'amount', value: (row) => row.charged, sortable: true }
const ALLOWED: Column<Claim> = { name: 'allowed', title: 'Allowed', type: 'amount', value: (row) => row.allowed }
const PAID: Column<Claim> = { name: 'paid', title: 'Paid', type: 'amount', value: (row) => row.paid }

export const CLAIM_COLUMNS: Column<Claim>[] = [PATIENT, ID, PAYER, VISIT, STATE, CHARGED]

export const WIDE_COLUMNS: Column<Claim>[] = [ID, PATIENT, PAYER, VISIT, STATE, CHANGED, CHARGED, ALLOWED, PAID]

export const CLAIM_FILTERS: Filter[] = [
  { type: 'search', name: 'q', label: 'Patient' },
  { type: 'choice', name: 'state', label: 'State', options: Object.entries(CLAIM_STATES).map(([value, { word }]) => ({ value, label: word })) },
]
