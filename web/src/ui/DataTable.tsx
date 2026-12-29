import { TableOutlined } from '@ant-design/icons'
import { Button, Checkbox, Drawer, Popover, Table, type TableColumnType } from 'antd'
import { useRef, useState, type ComponentProps, type Key, type KeyboardEvent, type MouseEvent, type ReactNode } from 'react'
import { Link, useLocation } from 'react-router'
import { PLACE, useAddress } from './address'
import { Amount, showMoney } from './Amount'
import { ClaimPassage, type Passage } from './ClaimPassage'
import { useKept } from './kept'
import { asFailure } from './failure'
import { FilterBar, type Filter } from './FilterBar'
import { IdText } from './IdText'
import { PartBoundary } from './PartBoundary'
import { useSettings } from './settings'
import { StateView } from './StateView'
import { StatusTag, type StateMap } from './StatusTag'
import { HEADER_HEIGHT } from './theme'
import { When } from './When'

interface ColumnBase {
  name: string
  title: string
  width?: number
  sortable?: boolean
  optional?: boolean
}

export type Column<Row> = ColumnBase &
  (
    | { type: 'text'; to?: (row: Row) => string; value: (row: Row) => string | null | undefined }
    | { type: 'time'; to?: (row: Row) => string; value: (row: Row) => string | null | undefined }
    | { type: 'id'; value: (row: Row) => string | null | undefined }
    | { type: 'amount'; value: (row: Row) => number | null | undefined }
    | { type: 'number'; unit: string; value: (row: Row) => number | null | undefined }
    | { type: 'passage'; value: (row: Row) => Passage }
    | { type: 'state'; value: (row: Row) => string | null | undefined; states: StateMap }
  )

export interface ListAnswer<Row> {
  data: readonly Row[] | undefined
  error: Error | null
  isPending: boolean
  dataUpdatedAt: number
  refetch: () => unknown
}

interface RowDetail<Row> {
  title: (row: Row) => string
  body: (row: Row) => ReactNode
}

interface DataTableProps<Row> {
  name: string
  prefix?: string
  label: string
  answer: ListAnswer<Row>
  columns: Column<Row>[]
  rowId: (row: Row) => string
  next?: string | undefined
  filters?: Filter[]
  empty: { title: string; next?: ReactNode }
  detail?: RowDetail<Row>
  choice?: RowChoice<Row> | undefined
}

interface RowChoice<Row> {
  label: (row: Row) => string
  chosen: string[]
  onChange: (chosen: string[]) => void
}

const WIDTH: Record<Column<unknown>['type'], number> = { text: 200, amount: 120, number: 120, time: 220, state: 150, id: 170, passage: 250 }
const CHOICE_WIDTH = 44
const CELL_PADDING = 24
const DIGIT_WIDTH = 8
const VIRTUAL_ABOVE = 200
const VIRTUAL_HEIGHT = 600
const NOTHING = '–'
const QUIET = { spinning: false, 'aria-live': undefined, 'aria-busy': undefined }
const HALVES = { table: Half, header: { table: Half } }

function Half(props: ComponentProps<'table'>) {
  return <table {...props} role="presentation" />
}

function isControl(target: EventTarget) {
  return target instanceof Element && target.closest('button, a, input') !== null
}

function isMarkingText() {
  return getSelection()?.isCollapsed === false
}

function cell<Row>(column: Column<Row>, row: Row): ReactNode {
  if (column.type === 'amount') {
    const cents = column.value(row)
    return typeof cents === 'number' ? <Amount cents={cents} /> : NOTHING
  }
  if (column.type === 'number') {
    const count = column.value(row)
    return typeof count === 'number' ? <span className="cb-figures">{`${String(count)} ${column.unit}`}</span> : NOTHING
  }
  if (column.type === 'passage') return <ClaimPassage {...column.value(row)} />
  const value = column.value(row)
  if (value === null || value === undefined || value === '') return NOTHING
  switch (column.type) {
    case 'time':
      return column.to ? (
        <Link to={column.to(row)}>
          <When at={value} plain />
        </Link>
      ) : (
        <When at={value} plain />
      )
    case 'id':
      return <IdText id={value} />
    case 'state':
      return <StatusTag state={value} states={column.states} />
    case 'text':
      return (
        <span className="cb-one-line" title={value} dir="auto">
          {column.to ? <Link to={column.to(row)}>{value}</Link> : value}
        </span>
      )
  }
}

function widthOf<Row>(column: Column<Row>, rows: readonly Row[], locale: string) {
  if (column.width !== undefined) return column.width
  if (column.type !== 'amount') return WIDTH[column.type]
  const largest = rows.reduce((most, row) => Math.max(most, Math.abs(column.value(row) ?? 0)), 0)
  return Math.max(WIDTH.amount, CELL_PADDING + showMoney(-largest, locale).length * DIGIT_WIDTH)
}

function ColumnChoice<Row>({ columns, hidden, onChange }: { columns: Column<Row>[]; hidden: string[]; onChange: (hidden: string[]) => void }) {
  const optional = columns.filter((column) => column.optional)
  const boxes = (
    <Checkbox.Group
      className="cb-column-choice"
      options={optional.map(({ name, title }) => ({ value: name, label: title }))}
      value={optional.map(({ name }) => name).filter((name) => !hidden.includes(name))}
      onChange={(shown) => {
        onChange(optional.map(({ name }) => name).filter((name) => !shown.includes(name)))
      }}
    />
  )
  return (
    <Popover content={boxes} trigger="click" placement="bottomRight">
      <Button type="text" icon={<TableOutlined aria-hidden />}>
        Columns
      </Button>
    </Popover>
  )
}

function choiceColumn<Row>({ label, chosen, onChange }: RowChoice<Row>, rows: readonly Row[], rowId: (row: Row) => string): TableColumnType<Row> {
  const all = rows.map(rowId)
  const picked = all.filter((id) => chosen.includes(id))
  return {
    key: 'choice',
    width: CHOICE_WIDTH,
    title: (
      <Checkbox
        aria-label="All on this page"
        checked={picked.length === all.length}
        indeterminate={picked.length > 0 && picked.length < all.length}
        onChange={({ target }) => {
          onChange(target.checked ? all : [])
        }}
      />
    ),
    onHeaderCell: () => ({ role: 'columnheader' }),
    onCell: () => ({ role: 'cell' }),
    render: (_value: unknown, row: Row) => (
      <Checkbox
        aria-label={label(row)}
        checked={picked.includes(rowId(row))}
        onChange={({ target }) => {
          onChange(target.checked ? [...picked, rowId(row)] : picked.filter((id) => id !== rowId(row)))
        }}
      />
    ),
  }
}

function Pages({ next, prefix, onTurn }: { next: string | undefined; prefix: string | undefined; onTurn: () => void }) {
  const { read, change } = useAddress(prefix)
  const later = read(PLACE) !== null
  if (!later && !next) return null
  return (
    <nav aria-label="Pages" className="cb-pages">
      <Button
        disabled={!later}
        onClick={() => {
          change({})
          onTurn()
        }}
      >
        First page
      </Button>
      <Button
        disabled={!next}
        onClick={() => {
          change({ [PLACE]: next })
          onTurn()
        }}
      >
        Next page
      </Button>
    </nav>
  )
}

function reachByKey(table: HTMLElement | null) {
  const part = table?.querySelector('.ant-table-body, .ant-table-content')
  if (!part || part.querySelector('a, button, .cb-opens')) return
  part.querySelectorAll<HTMLElement>('.ant-table-row').forEach((row, place) => {
    if (place === 0) row.tabIndex = 0
    else row.removeAttribute('tabindex')
  })
}

function Rows<Row extends object>(props: DataTableProps<Row> & { rows: readonly Row[]; hidden: string[]; onTurn: () => void }) {
  const { label, columns, rows, rowId, next, filters = [], empty, detail, choice, hidden, prefix, onTurn } = props
  const { read, change } = useAddress(prefix)
  const { locale } = useSettings()
  const sort = read('sort') ?? ''
  const pages = <Pages next={next} prefix={prefix} onTurn={onTurn} />

  if (rows.length === 0 && (next || read(PLACE))) {
    return (
      <>
        <StateView kind="empty" title="There is nothing on this page any more" />
        {pages}
      </>
    )
  }
  if (rows.length === 0 && filters.some((filter) => read(filter.name))) {
    return (
      <StateView kind="empty" title="Nothing matches these filters">
        <p>Change or clear a filter to see more.</p>
      </StateView>
    )
  }
  if (rows.length === 0) {
    return (
      <StateView kind="empty" title={empty.title}>
        {empty.next}
      </StateView>
    )
  }

  const shown = columns.filter((column) => !(column.optional && hidden.includes(column.name)))
  const flexible = shown.find((column) => column.type === 'text' && column.width === undefined)
  const width = shown.reduce((total, column) => total + widthOf(column, rows, locale), choice ? CHOICE_WIDTH : 0)
  const virtual = rows.length > VIRTUAL_ABOVE
  const tableColumns = shown.map((column): TableColumnType<Row> => {
    const direction = sort === column.name ? 'ascend' : sort === `-${column.name}` ? 'descend' : null
    return {
      key: column.name,
      title: column.title,
      onHeaderCell: () => ({ role: 'columnheader' }),
      onCell: () => ({ role: 'cell' }),
      align: column.type === 'amount' || column.type === 'number' ? 'right' : 'left',
      ...(column === flexible && !virtual ? {} : { width: widthOf(column, rows, locale) }),
      ...(column.sortable ? { sorter: true, sortOrder: direction } : {}),
      render: (_value: unknown, row: Row) => cell(column, row),
    }
  })

  if (choice) tableColumns.unshift(choiceColumn(choice, rows, rowId))

  const open = (row: Row) => {
    if (props.answer.isPending) return
    change({ open: rowId(row) }, { keepPlace: true, replace: true })
  }

  return (
    <>
      <div
        ref={(table) => {
          reachByKey(table)
        }}
        role="table"
        aria-label={label}
        aria-rowcount={rows.length + 1}
      >
        <Table<Row>
          components={HALVES}
          loading={QUIET}
          onHeaderRow={() => ({ role: 'row', 'aria-rowindex': 1 })}
          className="cb-table"
          size="small"
          tableLayout="fixed"
          rowKey={(row): Key => rowId(row)}
          pagination={false}
          showSorterTooltip={false}
          dataSource={rows}
          columns={tableColumns}
          virtual={virtual}
          scroll={virtual ? { x: width, y: VIRTUAL_HEIGHT } : { x: width }}
          {...(virtual ? {} : { sticky: { offsetHeader: HEADER_HEIGHT } })}
          rowClassName={(row) => (rowId(row) === read('open') ? 'ant-table-row-selected' : '')}
          onChange={(_pages, _filters, sorter) => {
            const { columnKey, order } = Array.isArray(sorter) ? { columnKey: undefined, order: undefined } : sorter
            change({ sort: order ? `${order === 'descend' ? '-' : ''}${String(columnKey)}` : undefined })
          }}
          onRow={(row, index = 0) => ({
            role: 'row',
            'aria-rowindex': index + 2,
            ...(detail
              ? {
                  tabIndex: 0,
                  className: 'cb-opens',
                  onClick: (event: MouseEvent) => {
                    if (!isControl(event.target) && !isMarkingText()) open(row)
                  },
                  onKeyDown: (event: KeyboardEvent) => {
                    if (event.key === 'Enter' && !isControl(event.target)) open(row)
                  },
                }
              : {}),
          })}
        />
      </div>
      {pages}
    </>
  )
}

function Body<Row>({ detail, row }: { detail: RowDetail<Row>; row: Row }) {
  return detail.body(row)
}

function Detail<Row>({ detail, rows, rowId, prefix }: { detail: RowDetail<Row>; rows: readonly Row[]; rowId: (row: Row) => string; prefix: string | undefined }) {
  const { read, change } = useAddress(prefix)
  const [seen, setSeen] = useState<Row>()
  const wanted = read('open')
  const found = rows.find((row) => rowId(row) === wanted)
  if (found && found !== seen) setSeen(found)
  const shown = seen && (wanted === null || rowId(seen) === wanted) ? seen : undefined
  return (
    <Drawer
      title={<span className="cb-long-text">{shown ? detail.title(shown) : ''}</span>}
      size={480}
      destroyOnHidden
      open={wanted !== null}
      onClose={() => {
        change({ open: undefined }, { keepPlace: true, replace: true })
      }}
    >
      {shown ? (
        <PartBoundary about={rowId(shown)}>
          <Body key={rowId(shown)} detail={detail} row={shown} />
        </PartBoundary>
      ) : (
        <StateView kind="empty" title="This entry is not on this page">
          <p>Close this and search for it in the list.</p>
        </StateView>
      )}
    </Drawer>
  )
}

function Answer<Row extends object>(props: DataTableProps<Row> & { hidden: string[] }) {
  const { answer, label, next } = props
  const { data, error, isPending, dataUpdatedAt, refetch } = answer
  const whole = useRef<HTMLDivElement>(null)
  const [last, setLast] = useState({ data, next })
  if (data && (last.data !== data || last.next !== next)) setLast({ data, next })
  const loading = `Loading ${label.toLowerCase()}`
  if (isPending && !last.data) return <StateView kind="loading" shape="rows" label={loading} />
  const shown = isPending ? last : { data, next }
  if (!shown.data) {
    return <StateView kind="error" title={`The ${label.toLowerCase()} could not be loaded`} failure={asFailure(error)} onRetry={refetch} />
  }
  return (
    <PartBoundary>
      {error ? <StateView kind="old" since={new Date(dataUpdatedAt).toISOString()} failure={asFailure(error)} onRetry={refetch} /> : null}
      <div ref={whole} role="group" aria-label={label} aria-busy={isPending} tabIndex={-1} className="cb-list">
        {isPending ? <span role="status" aria-label={loading} className="cb-unseen" /> : null}
        <Rows {...props} rows={shown.data} next={shown.next} onTurn={() => whole.current?.focus()} />
      </div>
      {props.detail ? <Detail detail={props.detail} rows={shown.data} rowId={props.rowId} prefix={props.prefix} /> : null}
    </PartBoundary>
  )
}

export function DataTable<Row extends object>(props: DataTableProps<Row>) {
  const { name, columns, filters, answer, prefix } = props
  const { pathname } = useLocation()
  const [hidden, setHidden] = useKept('hidden', name)
  const choice = columns.some((column) => column.optional) && (answer.data?.length ?? 0) > 0
  return (
    <>
      {filters || choice ? (
        <div className="cb-table-tools">
          {filters ? <FilterBar filters={filters} prefix={prefix} /> : null}
          {choice ? <ColumnChoice columns={columns} hidden={hidden} onChange={setHidden} /> : null}
        </div>
      ) : null}
      <Answer key={`${pathname} ${name}`} {...props} hidden={hidden} />
    </>
  )
}
