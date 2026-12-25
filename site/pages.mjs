import { load } from 'js-yaml'
import { cpSync, globSync, mkdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs'
import { dirname, join, normalize } from 'node:path/posix'

const ROOT = join(import.meta.dirname, '..')
const CACHE = join(import.meta.dirname, '.cache')
const BASE = '/claimbuoy-rcm'
const SOURCE = 'https://github.com/ashrafulsh/claimbuoy-rcm/blob/dev/'

const pages = new Map()
for (const file of globSync('docs/**/*.md', { cwd: ROOT })) pages.set(file, file.slice('docs/'.length))
for (const file of globSync('site/pages/**/*.md', { cwd: ROOT })) pages.set(file, file.slice('site/pages/'.length))
pages.set('CHANGELOG.md', 'changelog.md')

const addressOf = (page) => `${BASE}/${page.replace(/\.md$/, '').replace(/(^|\/)(README|index)$/, '$1').toLowerCase()}`.replace(/\/?$/, '/')
const escaped = (text) => text.replaceAll('&', '&amp;').replaceAll('<', '&lt;').replaceAll('>', '&gt;')

function linked(file, target) {
  if (/^(?:[a-z]+:|#)/.test(target)) return target
  const [path, part] = target.split('#')
  const meant = normalize(join(dirname(file), path))
  const anchor = part ? `#${part}` : ''
  const page = meant === 'site/pages/architecture/messages.md' ? 'architecture/messages.md' : pages.get(meant)
  if (page) return addressOf(page) + anchor
  return /^docs\/.*\.png$/.test(meant) ? `${BASE}/${meant.slice('docs/'.length)}` : SOURCE + meant + anchor
}

function keep(page, title, body) {
  const target = join(CACHE, 'docs', page.replace(/(^|\/)README\.md$/, '$1index.md').toLowerCase())
  mkdirSync(dirname(target), { recursive: true })
  writeFileSync(target, `---\ntitle: ${JSON.stringify(title)}\neditUrl: false\n---\n${body}`)
}

rmSync(CACHE, { recursive: true, force: true })
for (const [file, page] of pages) {
  const text = readFileSync(join(ROOT, file), 'utf8')
  const [, title, body] = /^# (.+)\n([^]*)$/.exec(text) ?? []
  if (!title) throw new Error(`${file} does not begin with a heading`)
  const shown = body
    .replace(/(\]\()([^)\s]+)(\))/g, (_, open, target, close) => open + linked(file, target) + close)
    .replace(/```mermaid\n([^]*?)```/g, (_, drawing) => `<pre class="mermaid">${escaped(drawing).replaceAll('\n\n', '\n')}</pre>`)
  keep(page, title, shown)
}

const { topics, queues } = load(readFileSync(join(ROOT, 'contracts/messages.yaml'), 'utf8'))
const list = (names) => names.map((name) => `\`${name}\``).join(', ')
keep(
  'architecture/messages.md',
  'Topics and queues',
  `
Made from [contracts/messages.yaml](${SOURCE}contracts/messages.yaml), the one list that the services, their rights on the brokers and this page share. It holds the messages of the whole plan; the [changelog](${BASE}/changelog/) says which features exist.

## Topics in Kafka: facts

| Topic | Written by | Read by | Kept | Events |
|---|---|---|---|---|
${topics.map(({ name, owner, writers = [owner], readers, kept, events }) => `| \`${name}\` | ${writers.join(', ')} | ${readers.join(', ')} | ${kept} | ${list(events)} |`).join('\n')}

## Queues in RabbitMQ: work

| Queue | Given by | Done by | Jobs | Tries again |
|---|---|---|---|---|
${queues.map(({ name, writer, reader, jobs, retry }) => `| \`${name}\` | ${writer} | ${reader} | ${list(jobs)} | ${retry ? `${retry.times} times, after ${retry.first} up to ${retry.longest}` : 'as the default'} |`).join('\n')}
`,
)

cpSync(join(ROOT, 'docs/gallery'), join(CACHE, 'public/gallery'), { recursive: true })
cpSync(join(ROOT, 'web/public/favicon.svg'), join(CACHE, 'public/favicon.svg'))
