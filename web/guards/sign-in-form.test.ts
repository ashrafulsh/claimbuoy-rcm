import { readFileSync } from 'node:fs'
import { expect, test } from 'vitest'
import { color } from '../src/ui/theme'

test('the sign-in form has only the colours of the theme', () => {
  const css = readFileSync('../deploy/keycloak/theme/login/resources/css/claimbuoy.css', 'utf8')
  const used = new Set(css.match(/#[0-9a-f]{6}\b/gi)?.map((hex) => hex.toUpperCase()))

  expect(used.size).toBeGreaterThan(5)
  expect([...used].filter((hex) => !Object.values(color).includes(hex))).toEqual([])
})
