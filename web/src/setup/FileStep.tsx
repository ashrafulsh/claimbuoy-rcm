import { useId, useState } from 'react'
import type { BadRow } from '../../target/generated/billing'
import { ActionButton } from '../ui'

interface FileStepProps {
  isFirst: boolean
  header: string
  running: string
  limit?: string
  onLoad: (file: File) => Promise<unknown>
}

export function FileStep({ isFirst, header, running, limit = 'up to 200 MB', onLoad }: FileStepProps) {
  const [file, setFile] = useState<File>()
  const id = useId()
  return (
    <section>
      <h2>{isFirst ? 'Load the file' : 'Load another file'}</h2>
      <div className="cb-field cb-file">
        <label htmlFor={id}>CSV in UTF-8, {limit}, with this first line:</label>
        <code>{header}</code>
        <input
          id={id}
          type="file"
          accept=".csv,text/csv"
          onChange={({ target }) => {
            setFile(target.files?.[0])
          }}
        />
      </div>
      <ActionButton
        action="Load and check"
        running={running}
        disabled={!file}
        onAct={async () => {
          if (file) await onLoad(file)
        }}
      />
    </section>
  )
}

export function BadRows({ rows, next = 'Nothing of the file was kept. Repair the rows and load it again.' }: { rows: BadRow[]; next?: string }) {
  return (
    <section>
      <h2>{rows.length < 100 ? 'These rows are wrong' : 'The first 100 wrong rows'}</h2>
      <p>{next}</p>
      <dl className="cb-facts">
        {rows.map(({ line, detail }, row) => (
          <div key={row} className="cb-fact">
            <dt className="cb-figures">{line ? `Line ${String(line)}` : 'File'}</dt>
            <dd dir="auto">{detail}</dd>
          </div>
        ))}
      </dl>
    </section>
  )
}
