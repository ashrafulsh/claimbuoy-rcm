import { Amount } from './Amount'
import { DataTable, type Column, type ListAnswer } from './DataTable'

interface LedgerTableProps<Row> {
  name: string
  label: string
  answer: ListAnswer<Row>
  columns: Column<Row>[]
  rowId: (row: Row) => string
  cents: (row: Row) => number
  sum?: string | undefined
  running?: boolean
  empty: { title: string }
}

type Counted<Row> = { row: Row; cents: number; balance: number }

function onRow<Row>(column: Column<Row>): Column<Counted<Row>> {
  const { value } = column
  const link = 'to' in column && column.to ? { to: ({ row }: Counted<Row>) => column.to?.(row) ?? '' } : {}
  return { ...column, ...link, value: ({ row }: Counted<Row>) => value(row) } as Column<Counted<Row>>
}

export function LedgerTable<Row extends object>({ name, label, answer, columns, rowId, cents, sum, running = false, empty }: LedgerTableProps<Row>) {
  let balance = 0
  const counted = answer.data?.map((row) => {
    balance += cents(row)
    return { row, cents: cents(row), balance }
  })
  const amounts: Column<Counted<Row>>[] = [
    { name: 'debit', title: 'Debit', type: 'amount', value: (line) => (line.cents > 0 ? line.cents : null) },
    { name: 'credit', title: 'Credit', type: 'amount', value: (line) => (line.cents < 0 ? -line.cents : null) },
    ...(running ? ([{ name: 'balance', title: 'Balance', type: 'amount', value: (line) => line.balance }] as Column<Counted<Row>>[]) : []),
  ]
  return (
    <>
      <DataTable<Counted<Row>>
        name={name}
        label={label}
        answer={{ ...answer, data: counted }}
        columns={[...columns.map(onRow), ...amounts]}
        rowId={({ row }) => rowId(row)}
        empty={empty}
      />
      {sum && counted?.length ? (
        <p className="cb-ledger-sum">
          {sum} <Amount cents={balance} />
        </p>
      ) : null}
    </>
  )
}
