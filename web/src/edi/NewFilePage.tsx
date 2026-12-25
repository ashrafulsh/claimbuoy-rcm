import { useId, useState } from 'react'
import { useNavigate } from 'react-router'
import { uploadFile, useListPartners, type PartnerPage } from '../../target/generated/edi'
import { ActionButton, ButtonLink, PageHeader, Select, StateView } from '../ui'

const MOST = 100

export function NewFilePage() {
  const navigate = useNavigate()
  const [chosen, setChosen] = useState<string>()
  const [file, setFile] = useState<File>()
  const ids = { partner: useId(), file: useId() }
  const { data, error, isPending, refetch } = useListPartners<PartnerPage, Error>({ limit: MOST })
  if (isPending) return <StateView kind="loading" shape="form" label="Loading the partners" />
  if (!data) return <StateView kind="error" title="The partners could not be loaded" failure={error} onRetry={refetch} />
  const only = data.items.length === 1 ? data.items[0]?.id : undefined
  const partner = chosen ?? only
  return (
    <>
      <PageHeader title="Hand in a file">
        <span>For a file that a partner gave you in another way. It goes through the same checks as one from the mailbox.</span>
      </PageHeader>
      {data.items.length === 0 ? (
        <StateView kind="empty" title="No partner yet">
          <p>A file belongs to the partner it came from. Add the partner first.</p>
          <ButtonLink to="/setup/partners/new">Add partner</ButtonLink>
        </StateView>
      ) : (
        <>
          <div className="cb-field">
            <label htmlFor={ids.partner}>Partner</label>
            <Select id={ids.partner} placeholder="Pick a partner" value={partner} options={data.items.map(({ id, name }) => ({ value: id, label: name }))} onChange={setChosen} />
          </div>
          <div className="cb-field cb-file">
            <label htmlFor={ids.file}>X12 file, up to 50 MB</label>
            <input
              id={ids.file}
              type="file"
              onChange={({ target }) => {
                setFile(target.files?.[0])
              }}
            />
          </div>
          <ActionButton
            action="Hand in"
            running="The file is on its way"
            disabled={!file || !partner}
            onAct={async () => {
              if (!file || !partner) return
              const { id } = await uploadFile({ partnerId: partner, name: file.name }, file)
              await navigate(`/edi/files/${id}`)
            }}
          />
        </>
      )}
    </>
  )
}
