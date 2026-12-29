export interface FieldFault {
  pointer: string
  detail: string
}

export interface Failure {
  message: string
  status?: number | undefined
  traceId?: string | undefined
  type?: string | undefined
  faults?: FieldFault[] | undefined
}

const SIGN_IN_AGAIN = 'urn:claimbuoy:problem:step-up-required'

export function needsNewSignIn({ type }: Failure) {
  return type === SIGN_IN_AGAIN
}

export function asFailure(thrown: unknown): Failure {
  return thrown instanceof Error ? thrown : { message: String(thrown) }
}
