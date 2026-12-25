import { getReadFileContentUrl } from '../../target/generated/edi'
import { RequestFailed } from '../api/request'

export const SHOWN_BYTES = 200_000

export const contentAddress = getReadFileContentUrl

function firstBytes(most: number) {
  let left = most
  return new TransformStream<Uint8Array<ArrayBuffer>, Uint8Array<ArrayBuffer>>({
    transform(part, stream) {
      stream.enqueue(part.subarray(0, left))
      left -= part.length
      if (left <= 0) stream.terminate()
    },
  })
}

export async function readFirstPart(id: string) {
  const answer = await fetch(contentAddress(id)).catch(() => {
    throw new RequestFailed('The server cannot be reached. Try again in a moment.', '')
  })
  if (!answer.ok || !answer.body) {
    const problem = (await answer.json().catch(() => undefined)) as { detail?: string } | undefined
    throw new RequestFailed(problem?.detail ?? `The server answered ${String(answer.status)}.`, '', answer.status)
  }
  return new Response(answer.body.pipeThrough(firstBytes(SHOWN_BYTES))).text()
}
