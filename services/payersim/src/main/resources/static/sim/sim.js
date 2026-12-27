const scenarios = [
  'pays per contract',
  'leaves the deductible to the patient',
  'pays, the refusal of an envelope is the switch above',
  'refuses the first claim of a member with a 277CA, takes the next',
  'denies: no authorization',
  'denies: filed late',
  'denies as a duplicate',
  'denies one of two lines, authorizes one unit less',
  'pays 8.26 % too little',
  'pays, takes back and corrects',
  'announces a takeback and collects it later',
  'pays first, then is ready for the secondary',
  'waits 14 days, then pays; decides on an authorization later',
  'bundles the second line',
  'sends an 835 that does not balance',
  'sends the 835 twice',
  'splits a claim over two 835s',
  'pays zero, all to the patient',
  'coverage is inactive in the 271, no authorization',
  'does not answer a question in time',
]

const at = (id) => document.getElementById(id)
const partner = () => at('partner').value

function row(cells) {
  const line = document.createElement('tr')
  cells.forEach((text, place) => {
    const cell = line.insertCell()
    cell.textContent = text
    if (typeof text === 'number' && place > 0) cell.className = 'number'
  })
  return line
}

function say(text, wrong = false) {
  at('said').textContent = text
  at('said').className = wrong ? 'wrong' : ''
}

async function ask(path, body) {
  const answer = await fetch(`/sim/admin/${encodeURIComponent(partner())}/${path}`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(body ?? {}),
  })
  const said = answer.status === 204 ? undefined : await answer.json()
  if (!answer.ok) throw new Error(said?.detail ?? 'That did not work.')
  return said
}

async function show() {
  const mailbox = await ask('open')
  at('address').textContent = `http://payersim:21414/mailbox/${partner()}`
  at('sender').textContent = mailbox.senderId
  at('receiver').textContent = mailbox.receiverId
  at('secret').textContent = mailbox.secret
  at('waiting').textContent = mailbox.waitingAnswers
  at('rejects').checked = mailbox.rejectsEnvelopes
  at('files').replaceChildren(
    ...mailbox.files.map((file) =>
      row([
        file.direction === 'IN' ? 'from ClaimBuoy' : 'to ClaimBuoy',
        file.name,
        file.size,
        file.claims,
        new Date(file.at).toLocaleTimeString(),
        file.direction === 'IN' || file.confirmed ? 'yes' : 'not yet',
      ]),
    ),
  )
  at('claims').replaceChildren(
    ...mailbox.claims.map((claim) => {
      const line = row([
        claim.payerRef,
        claim.memberId,
        claim.pcn,
        claim.frequency,
        `$${(claim.chargeCents / 100).toFixed(2)}`,
        claim.answered ? 'yes' : 'not yet',
        new Date(claim.at).toLocaleTimeString(),
      ])
      line.cells[4].className = 'number'
      return line
    }),
  )
  at('authorizations').replaceChildren(
    ...mailbox.authorizations.map((one) =>
      row([
        one.route === 'FHIR' ? 'FHIR' : '278',
        one.memberId,
        one.services,
        { APPROVED: 'given', PARTIAL: 'given in part', DENIED: 'refused', PENDED: 'not yet' }[
          one.state
        ],
        ['APPROVED', 'PARTIAL'].includes(one.state) ? one.number : '',
        new Date(one.at).toLocaleTimeString(),
      ]),
    ),
  )
  at('mailbox').hidden = false
}

async function act(work, said) {
  try {
    const result = await work()
    await show()
    say(typeof said === 'function' ? said(result) : said)
  } catch (failure) {
    say(failure.message, true)
  }
}

at('table').replaceChildren(
  ...scenarios.map((text, place) => row([String(place + 1).padStart(2, '0'), text])),
)
at('open').addEventListener('submit', (event) => {
  event.preventDefault()
  act(async () => {}, 'Open')
})
document.querySelectorAll('[data-sample]').forEach((button) =>
  button.addEventListener('click', () =>
    act(() => ask('samples', { sample: button.dataset.sample }), 'Ready to be fetched'),
  ),
)
document.querySelector('[data-do=again]').addEventListener('click', () =>
  act(() => ask('again'), 'The last file is ready once more'),
)
document.querySelector('[data-do=again-renumbered]').addEventListener('click', () =>
  act(() => ask('again-renumbered'), 'The last file is ready under a new number'),
)
document.querySelector('[data-do=advance]').addEventListener('click', () =>
  act(
    () => ask('advance'),
    ({ answers }) => (answers === 1 ? '1 answer is ready' : `${answers} answers are ready`),
  ),
)
at('rejects').addEventListener('change', (event) =>
  act(() => ask('envelopes', { rejects: event.target.checked }), 'Saved'),
)
setInterval(() => {
  if (!at('mailbox').hidden && !document.hidden) show().catch(() => {})
}, 5000)
