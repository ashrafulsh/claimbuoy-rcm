export function filled(what: string) {
  return (value: unknown) => (typeof value === 'string' && value.trim() ? undefined : `Write ${what}.`)
}

export function picked(what: string) {
  return (value: unknown) => (value ? undefined : `Pick ${what}.`)
}

export function matches(pattern: RegExp, fault: string) {
  return (value: unknown) => (typeof value === 'string' && pattern.test(value) ? undefined : fault)
}

const MISSING = [403, 404]

export function isMissing(failure: Error) {
  return 'status' in failure && MISSING.includes(failure.status as number)
}

export function asRead(version: number) {
  return { headers: { 'If-Match': `"${String(version)}"` } }
}
