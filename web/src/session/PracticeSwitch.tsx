import { Select, useKept } from '../ui'
import { useSession } from './session'

const ALL = ''

export function usePracticeInView() {
  const { me } = useSession()
  const [[kept], keep] = useKept('practice')
  return {
    inView: me.practices.find(({ id }) => id === kept),
    choose: (id: string) => {
      keep(id === ALL ? [] : [id])
    },
  }
}

export function PracticeSwitch() {
  const { me } = useSession()
  const { inView, choose } = usePracticeInView()
  const [first, ...others] = me.practices
  if (!first) return 'No client is assigned to you'
  if (others.length === 0) return first.name
  return (
    <Select
      aria-label="Client in view"
      variant="borderless"
      popupMatchSelectWidth={false}
      value={inView?.id ?? ALL}
      options={[{ value: ALL, label: 'All my clients' }, ...me.practices.map(({ id, code, name }) => ({ value: id, label: `${name} (${code})` }))]}
      onChange={choose}
    />
  )
}
