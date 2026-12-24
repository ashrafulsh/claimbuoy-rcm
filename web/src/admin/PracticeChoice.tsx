import type { Me, PracticeName, UserPractices } from '../../target/generated/billing'
import { Checkbox, Select } from '../ui'

interface PracticeChoiceProps {
  practices: PracticeName[]
  value?: UserPractices
  onChange?: (chosen: UserPractices) => void
}

export const NO_PRACTICES: UserPractices = { allPractices: false, practiceIds: [] }

export function practicesOf({ allPractices, practiceIds }: UserPractices, me: Me, nameOf: (practice: PracticeName) => string) {
  if (allPractices) return 'All'
  const known = me.practices.filter(({ id }) => practiceIds.includes(id)).map(nameOf)
  const more = practiceIds.length - known.length
  return [...known, ...(more > 0 ? [`${String(more)} ${me.allPractices ? 'closed' : 'other'}`] : [])].join(', ') || 'None'
}

export function PracticeChoice({ practices, value = NO_PRACTICES, onChange }: PracticeChoiceProps) {
  const { allPractices, practiceIds } = value
  const open = practices.map(({ id, code, name }) => ({ value: id, label: `${code} ${name}` }))
  const closed = practiceIds.filter((id) => !practices.some((practice) => practice.id === id)).map((id) => ({ value: id, label: 'Closed practice' }))
  return (
    <div className="cb-choices">
      <Checkbox
        checked={allPractices}
        onChange={({ target }) => onChange?.({ allPractices: target.checked, practiceIds: target.checked ? [] : practiceIds })}
      >
        All practices, new ones too
      </Checkbox>
      {allPractices ? null : (
        <Select
          mode="multiple"
          aria-label="Practices this person sees"
          placeholder="Pick practices"
          optionFilterProp="label"
          value={practiceIds}
          options={[...open, ...closed]}
          onChange={(ids: string[]) => onChange?.({ allPractices: false, practiceIds: ids })}
        />
      )}
    </div>
  )
}
