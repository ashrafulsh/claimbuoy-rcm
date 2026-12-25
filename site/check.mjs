import { existsSync, globSync, readFileSync } from 'node:fs'
import { join } from 'node:path/posix'

const DIST = join(import.meta.dirname, 'dist')
const BASE = '/claimbuoy-rcm/'
const files = globSync('**/*.html', { cwd: DIST })
const html = new Map(files.map((file) => [file, readFileSync(join(DIST, file), 'utf8')]))
const broken = []

for (const [file, text] of html) {
  for (const [, target] of text.matchAll(/(?:href|src)="([^"]+)"/g)) {
    if (/^(?:https?:|data:|mailto:)/.test(target)) continue
    const [path, part] = target.split('#')
    const wanted = path === '' ? file : decodeURI(path).slice(BASE.length) + (path.endsWith('/') ? 'index.html' : '')
    const found = path === '' || (path.startsWith(BASE) && existsSync(join(DIST, wanted)))
    if (!found || (part && html.has(wanted) && !html.get(wanted).includes(`id="${decodeURIComponent(part)}"`))) broken.push(`${file}: ${target}`)
  }
}

if (files.length < 10 || broken.length > 0) {
  console.error(`${files.length} pages, broken links:\n${broken.join('\n')}`)
  process.exit(1)
}
console.log(`${files.length} pages, no broken link`)
