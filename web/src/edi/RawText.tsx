import { useState } from 'react'
import type { ExchangedFile } from '../../target/generated/edi'
import { useSession } from '../session/session'
import { ActionButton } from '../ui'
import { contentAddress, readFirstPart, SHOWN_BYTES } from './raw'

export function RawText({ file }: { file: ExchangedFile }) {
  const { me } = useSession()
  const [text, setText] = useState<string>()
  if (file.reason === 'TOO_LARGE') return null
  return (
    <section>
      <h2>Text of the file</h2>
      {me.allPractices ? (
        <>
          <p>It may hold names of patients. Each look at it leaves an entry in the audit trail.</p>
          {text === undefined ? (
            <ActionButton
              action="Show the text"
              running="Loading the text"
              onAct={async () => {
                setText(await readFirstPart(file.id))
              }}
            />
          ) : (
            <>
              <p>
                <a href={contentAddress(file.id)} download>
                  Download the whole file
                </a>
              </p>
              {file.bytes > SHOWN_BYTES ? <p>These are the first 200 KB.</p> : null}
              <pre className="cb-raw" tabIndex={0} aria-label="Text of the file">
                {text || 'The file is empty.'}
              </pre>
            </>
          )}
        </>
      ) : (
        <p>It may hold patients of every practice, so only a person with access to all practices may open it.</p>
      )}
    </section>
  )
}
