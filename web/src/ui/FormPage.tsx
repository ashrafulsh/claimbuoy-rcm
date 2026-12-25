import { WarningOutlined } from '@ant-design/icons'
import { Button, Form } from 'antd'
import { useEffect, useEffectEvent, useRef, useState, type KeyboardEvent, type ReactNode, type RefObject } from 'react'
import { asFailure, type Failure } from './failure'
import { Trace } from './StateView'

type Values = Record<string, unknown>
type Check = (value: unknown) => string | undefined

interface Newer<V> {
  values: Partial<V>
  version: number
}

interface FormPageProps<V extends object> {
  submit: string
  saved: string
  refused?: string
  initial?: Partial<V>
  version?: number
  onSave: (values: V, version: number) => Promise<unknown>
  other?: { action: string; onSave: (values: V, version: number) => Promise<unknown> }
  onLoadNewer?: () => Promise<Newer<V>>
  children: ReactNode
}

const NEWER_EXISTS = 412
const NEAREST = { focus: true, block: 'nearest', scrollMode: 'if-needed' } as const

function pathOf(pointer: string) {
  return pointer
    .replace(/^#?\//, '')
    .split('/')
    .map((part) => part.replaceAll('~1', '/').replaceAll('~0', '~'))
    .map((part) => (/^\d+$/.test(part) ? Number(part) : part))
}

function elementOf(field: unknown) {
  const element = field && typeof field === 'object' && 'nativeElement' in field ? field.nativeElement : field
  return element instanceof HTMLElement ? element : undefined
}

type FieldPath = string | (string | number)[]

export const useField = (name: (string | number)[]): unknown => Form.useWatch(name)

export function useFill() {
  const form = Form.useFormInstance<Values>()
  return {
    read: (name: (string | number)[]): unknown => form.getFieldValue(name),
    write: (name: (string | number)[], value: unknown) => {
      form.setFieldValue(name, value)
    },
  }
}

function firstInput(row: Element | null | undefined) {
  return row?.querySelector<HTMLElement>('input:not([type=hidden])')
}

function Entry({ focusRef, onKeyDown, children }: { focusRef: RefObject<boolean>; onKeyDown: (event: KeyboardEvent) => void; children: ReactNode }) {
  const row = useRef<HTMLDivElement>(null)
  useEffect(() => {
    if (!focusRef.current) return
    focusRef.current = false
    firstInput(row.current)?.focus()
  }, [focusRef])
  return (
    <div ref={row} data-entry onKeyDown={onKeyDown}>
      {children}
    </div>
  )
}

function AfterRemoval({ count, whole, goneRef }: { count: number; whole: RefObject<HTMLDivElement | null>; goneRef: RefObject<number | undefined> }) {
  useEffect(() => {
    if (goneRef.current === undefined) return
    const rows = whole.current?.querySelectorAll('[data-entry]') ?? []
    const next = firstInput(rows[Math.min(goneRef.current, rows.length - 1)]) ?? whole.current?.querySelector<HTMLElement>('button')
    goneRef.current = undefined
    next?.focus()
  }, [count, whole, goneRef])
  return null
}

interface FormListProps {
  name: string
  add: string
  most: number
  fresh: () => object
  enterAdds?: boolean
  className?: string
  children: (at: number, remove: ReactNode) => ReactNode
}

export function FormList({ name, add, most, fresh, enterAdds = false, className = 'cb-entries', children }: FormListProps) {
  const focusRef = useRef(false)
  const whole = useRef<HTMLDivElement>(null)
  const goneRef = useRef<number>(undefined)

  function goOn(event: KeyboardEvent, isLast: boolean, append: () => void) {
    if (!enterAdds || event.key !== 'Enter' || !(event.target instanceof HTMLInputElement)) return
    if (event.defaultPrevented && !event.target.closest('[data-enter-goes-on]')) return
    event.preventDefault()
    if (!isLast) {
      firstInput(event.target.closest('[data-entry]')?.nextElementSibling)?.focus()
      return
    }
    focusRef.current = true
    append()
  }

  return (
    <Form.List name={name}>
      {(entries, { add: append, remove }) => (
        <div ref={whole} className={className}>
          {entries.map(({ key, name: at }) => (
            <Entry
              key={key}
              focusRef={focusRef}
              onKeyDown={(event) => {
                goOn(event, at === entries.length - 1, () => {
                  if (entries.length < most) append(fresh())
                })
              }}
            >
              {children(
                at,
                <Button
                  onClick={() => {
                    goneRef.current = at
                    remove(at)
                  }}
                >
                  Remove
                </Button>,
              )}
            </Entry>
          ))}
          <AfterRemoval count={entries.length} whole={whole} goneRef={goneRef} />
          {entries.length < most ? (
            <div>
              <Button
                onClick={() => {
                  focusRef.current = enterAdds
                  append(fresh())
                }}
              >
                {add}
              </Button>
            </div>
          ) : null}
        </div>
      )}
    </Form.List>
  )
}

export function FormField({ name, label, check, children }: { name: FieldPath; label: string; check?: Check; children: ReactNode }) {
  const validator = (_rule: unknown, value: unknown) => {
    const fault = check?.(value)
    return fault ? Promise.reject(new Error(fault)) : Promise.resolve()
  }
  return (
    <Form.Item name={name} label={label} rules={[{ validator }]}>
      {children}
    </Form.Item>
  )
}

export function FormPage<V extends object>(props: FormPageProps<V>) {
  const { submit, saved, refused = 'Not saved', initial, version = 0, onSave, other, onLoadNewer, children } = props
  const [form] = Form.useForm<Values>()
  const busy = useRef(false)
  const typed = useRef(false)
  const byOther = useRef(false)
  const [phase, setPhase] = useState<'open' | 'saving' | 'saved'>('open')
  const [failure, setFailure] = useState<Failure>()
  const known = JSON.stringify(initial)
  const filled = useRef({ known, version })

  function fill(values: Values) {
    const empty = Object.fromEntries(Object.keys(form.getFieldsValue()).map((name) => [name, undefined]))
    form.setFieldsValue({ ...empty, ...values })
    typed.current = false
  }

  const takeOver = useEffectEvent(() => {
    if (busy.current) return
    if (typed.current && known !== filled.current.known && version !== filled.current.version) return
    if (initial && !typed.current) fill(initial as Values)
    filled.current = { known, version }
  })
  useEffect(() => {
    takeOver()
  }, [known, version])

  function showFaults(refused: Failure) {
    const byField = Object.groupBy(refused.faults ?? [], ({ pointer }) => pointer)
    const faults = Object.entries(byField).map(([pointer, ofField = []]) => ({ name: pathOf(pointer), errors: ofField.map(({ detail }) => detail) }))
    const shown = faults
      .flatMap((fault) => {
        const element = elementOf(form.getFieldInstance(fault.name)) ?? document.getElementById(fault.name.join('_'))
        return element ? [{ ...fault, element }] : []
      })
      .toSorted((one, other) => (one.element.compareDocumentPosition(other.element) & Node.DOCUMENT_POSITION_FOLLOWING ? -1 : 1))
    form.setFields(shown.map(({ name, errors }) => ({ name, errors })))
    const [first] = shown
    if (first) form.scrollToField(first.name, NEAREST)
    const unknown = faults.filter(({ name }) => !shown.some((fault) => fault.name === name)).flatMap(({ errors }) => errors)
    setFailure({ ...refused, message: [refused.message, ...unknown].join(' ') })
  }

  async function save(values: Values) {
    const way = other && byOther.current ? other.onSave : onSave
    byOther.current = false
    if (busy.current) return
    busy.current = true
    typed.current = false
    setPhase('saving')
    setFailure(undefined)
    try {
      const made = await way(values as V, filled.current.version)
      if (typeof made === 'number') filled.current = { known: '', version: made }
      if (!initial && !typed.current) fill({})
      setPhase(typed.current ? 'open' : 'saved')
    } catch (thrown) {
      typed.current = true
      setPhase('open')
      const { message, status, traceId, faults } = asFailure(thrown)
      showFaults({ message, status, traceId, faults })
    } finally {
      busy.current = false
    }
  }

  async function loadNewer(load: () => Promise<Newer<V>>, whole: HTMLFormElement | null) {
    if (busy.current) return
    busy.current = true
    try {
      const newer = await load()
      fill(newer.values as Values)
      filled.current = { known: JSON.stringify(newer.values), version: newer.version }
      setFailure(undefined)
      whole?.querySelector<HTMLElement>('.ant-form-item :is(input, textarea)')?.focus()
    } catch (thrown) {
      setFailure({ status: NEWER_EXISTS, message: asFailure(thrown).message })
    } finally {
      busy.current = false
    }
  }

  return (
    <Form
      className="cb-form"
      form={form}
      layout="vertical"
      requiredMark={false}
      initialValues={initial}
      scrollToFirstError={NEAREST}
      onFinish={(values) => void save(values)}
      onFinishFailed={() => {
        byOther.current = false
      }}
      onValuesChange={() => {
        typed.current = true
        setPhase((before) => (before === 'saved' ? 'open' : before))
      }}
    >
      {failure ? (
        <div role="alert" className="cb-form-failure">
          <p className="cb-state-title cb-danger">
            <WarningOutlined aria-hidden /> {failure.status === NEWER_EXISTS ? 'Somebody changed this in the meantime' : refused}
          </p>
          <p>{failure.message}</p>
          {failure.status === NEWER_EXISTS && onLoadNewer ? (
            <Button onClick={(event) => void loadNewer(onLoadNewer, event.currentTarget.closest('form'))}>Load the newer version</Button>
          ) : null}
          <Trace id={failure.traceId} />
        </div>
      ) : null}
      {children}
      <div className="cb-form-end">
        <Button type="primary" htmlType="submit" loading={phase === 'saving'}>
          {submit}
        </Button>
        {other ? (
          <Button
            htmlType="submit"
            disabled={phase === 'saving'}
            onClick={() => {
              byOther.current = true
            }}
          >
            {other.action}
          </Button>
        ) : null}
        <span role="status">{phase === 'saved' ? saved : ''}</span>
      </div>
    </Form>
  )
}
