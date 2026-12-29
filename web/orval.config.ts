import { defineConfig } from 'orval'

const client = (service: string, clean: boolean) => ({
  target: `target/generated/${service}.ts`,
  client: 'react-query' as const,
  httpClient: 'fetch' as const,
  clean,
  override: {
    mutator: { path: 'src/api/request.ts', name: 'request' },
    fetch: { includeHttpResponseReturnType: false },
  },
})

export default defineConfig({
  billing: {
    input: { target: '../contracts/openapi/billing.yaml', filters: { mode: 'exclude', tags: ['Grants'] } },
    output: client('billing', true),
  },
  edi: {
    input: { target: '../contracts/openapi/edi.yaml', filters: { mode: 'include', tags: ['Files', 'Partners', 'OutboundBatches', 'Remittances'] } },
    output: client('edi', false),
  },
  ledger: {
    input: { target: '../contracts/openapi/ledger.yaml', filters: { mode: 'include', tags: ['Journal', 'Periods', 'PostingExceptions', 'Postings', 'Deposits', 'Approvals', 'LedgerTasks', 'Unposting'] } },
    output: client('ledger', false),
  },
})
