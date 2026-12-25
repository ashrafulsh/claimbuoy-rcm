import { useState, type ReactNode } from 'react'
import { useParams } from 'react-router'
import { quotePrices, useGetContract, type Contract, type PriceQuestion, type PriceQuote, type QuestionLine } from '../../target/generated/billing'
import { filled, isMissing, matches } from '../admin/fields'
import { EntryNotFound } from '../session/access'
import { Amount, DayInput, FormField, FormList, FormPage, Input, InputNumber, MoneyInput, PageHeader, Select, StateView } from '../ui'
import { NO_PRICE, stepWords } from './prices'
import { dayIn } from './rules'

type Question = Pick<PriceQuestion, 'serviceDate' | 'lines'>

interface Shown {
  lines: QuestionLine[]
  quote: PriceQuote
}

const given = (what: string) => (value: unknown) => (typeof value === 'number' ? undefined : `Write ${what}.`)
const place = (value: unknown) => (!value || /^[A-Z0-9]{2}$/.test(value as string) ? undefined : 'Write 2 capital letters or digits.')

function LineFields({ at, remove }: { at: number; remove: ReactNode }) {
  return (
    <fieldset className="cb-entry">
      <legend>Line {at + 1}</legend>
      <div className="cb-pair">
        <FormField name={[at, 'code']} label="Code" check={matches(/^[A-Z0-9][A-Z0-9.-]{0,19}$/, 'Write a code such as ZZ101.')}>
          <Input autoComplete="off" autoCapitalize="characters" spellCheck={false} maxLength={20} />
        </FormField>
        <FormField name={[at, 'units']} label="Units" check={given('the units')}>
          <InputNumber min={1} max={9999} precision={0} />
        </FormField>
        <FormField name={[at, 'chargeCents']} label="Charge of the line" check={given('the charge')}>
          <MoneyInput />
        </FormField>
      </div>
      <div className="cb-pair">
        <FormField name={[at, 'modifiers']} label="Modifiers">
          <Select mode="tags" open={false} suffixIcon={null} maxCount={4} tokenSeparators={[',', ' ']} />
        </FormField>
        <FormField name={[at, 'placeOfService']} label="Place of service" check={place}>
          <Input autoComplete="off" autoCapitalize="characters" maxLength={2} />
        </FormField>
      </div>
      {remove}
    </fieldset>
  )
}

const asLine = ({ code, units, chargeCents, modifiers, placeOfService }: QuestionLine): QuestionLine => ({
  code,
  units,
  chargeCents,
  modifiers: modifiers ?? [],
  ...(placeOfService ? { placeOfService } : {}),
})

function Answer({ lines, quote }: Shown) {
  const priced = quote.lines.flatMap(({ expectedCents }) => (expectedCents === undefined ? [] : [expectedCents]))
  const missing = quote.lines.length - priced.length
  return (
    <section aria-label="Expected price" aria-live="polite">
      <h2>
        {priced.length === 0 ? (
          'No price'
        ) : (
          <>
            Expected <Amount cents={priced.reduce((sum, cents) => sum + cents, 0)} />
          </>
        )}
      </h2>
      {missing > 0 && priced.length > 0 ? <p>{missing === 1 ? 'One line has no price and is not in this sum.' : `${String(missing)} lines have no price and are not in this sum.`}</p> : null}
      {quote.lines.map(({ steps, expectedCents, reason }, at) => (
        <section key={at} aria-label={`Line ${String(at + 1)}`}>
          <h3>
            Line {at + 1}: {lines[at]?.code}
          </h3>
          <ol className="cb-steps">
            {steps.map((step) => (
              <li key={step.kind}>
                <span>{stepWords(step)}</span>
                <span className="cb-figures">{step.result}</span>
              </li>
            ))}
            <li className="cb-step-end">
              <span>{reason ? NO_PRICE[reason] : 'Expected'}</span>
              {expectedCents === undefined ? null : <Amount cents={expectedCents} />}
            </li>
          </ol>
        </section>
      ))}
    </section>
  )
}

export function TryPricePage() {
  const { id = '' } = useParams()
  const { data: contract, error, isPending, refetch } = useGetContract<Contract, Error>(id)
  const [shown, setShown] = useState<Shown>()
  const [initial] = useState<Partial<Question>>(() => ({ serviceDate: dayIn(Intl.DateTimeFormat().resolvedOptions().timeZone), lines: [{ units: 1 } as QuestionLine] }))
  if (isPending) return <StateView kind="loading" shape="form" label="Loading the contract" />
  if (!contract) {
    return isMissing(error) ? (
      <EntryNotFound what="contract" list="the contracts" />
    ) : (
      <StateView kind="error" title="This contract could not be loaded" failure={error} onRetry={refetch} />
    )
  }
  const { name, practiceId, practiceCode, payerId, payerName } = contract.head
  return (
    <>
      <PageHeader title={`Try a price: ${name}`}>
        <span>
          What {payerName} should pay {practiceCode} for the lines of one claim. The version valid on the date of service counts.
        </span>
      </PageHeader>
      <FormPage<Question>
        submit="Show the price"
        saved="The price is shown below"
        refused="No price was asked for"
        initial={initial}
        onSave={async ({ serviceDate, lines }) => {
          const asked = lines.map(asLine)
          setShown(undefined)
          setShown({ lines: asked, quote: await quotePrices({ practiceId, payerId, serviceDate, lines: asked }) })
        }}
      >
        <FormField name="serviceDate" label="Date of service" check={filled('the date of service')}>
          <DayInput />
        </FormField>
        <FormList name="lines" add="Add line" most={100} fresh={() => ({ units: 1 })}>
          {(at, remove) => <LineFields at={at} remove={remove} />}
        </FormList>
      </FormPage>
      {shown ? <Answer {...shown} /> : null}
    </>
  )
}
