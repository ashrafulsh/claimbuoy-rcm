import { Button } from 'antd'
import type { MouseEvent, ReactNode } from 'react'
import { useHref, useLinkClickHandler } from 'react-router'

export function ButtonLink({ to, children }: { to: string; children: ReactNode }) {
  const open = useLinkClickHandler<HTMLAnchorElement>(to)
  return (
    <Button
      type="primary"
      href={useHref(to)}
      onClick={(event) => {
        open(event as MouseEvent<HTMLAnchorElement>)
      }}
    >
      {children}
    </Button>
  )
}
