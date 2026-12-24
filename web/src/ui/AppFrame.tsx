import { MenuOutlined } from '@ant-design/icons'
import { Button, Drawer } from 'antd'
import { useState, type ReactNode } from 'react'
import { Link, matchPath, NavLink, useLocation } from 'react-router'

export interface Area {
  label: string
  pages: { to: string; label: string }[]
}

interface AppFrameProps {
  areas: Area[]
  client?: ReactNode
  search?: ReactNode
  account?: ReactNode
  children: ReactNode
}

function Pages({ area, onChoose }: { area: Area; onChoose?: () => void }) {
  return (
    <ul className="cb-pages-of-area">
      {area.pages.map(({ to, label }) => (
        <li key={to}>
          <NavLink to={to} onClick={onChoose}>
            {label}
          </NavLink>
        </li>
      ))}
    </ul>
  )
}

function Mark() {
  return (
    <svg className="cb-mark" viewBox="0 0 28 16" aria-hidden="true">
      <path d="M0 8h7M21 8h7" />
      <circle cx="14" cy="8" r="5.5" />
    </svg>
  )
}

export function AppFrame({ areas, client, search, account, children }: AppFrameProps) {
  const [open, setOpen] = useState(false)
  const { pathname } = useLocation()
  const shown = areas.find(({ pages }) => pages.some(({ to }) => matchPath({ path: to, end: false }, pathname)))
  const close = () => {
    setOpen(false)
  }
  return (
    <div className="cb-frame">
      <a className="cb-skip" href="#content">
        Skip to content
      </a>
      <header className="cb-head">
        <div className="cb-head-line">
          {areas.length > 0 ? (
            <Button
              className="cb-menu-button"
              type="text"
              icon={<MenuOutlined aria-hidden />}
              aria-label="Open the menu"
              onClick={() => {
                setOpen(true)
              }}
            />
          ) : null}
          <span className="cb-brand">
            <Mark />
            <span className="cb-brand-word">ClaimBuoy</span>
          </span>
          <nav aria-label="Main" className="cb-wide-only">
            <ul className="cb-areas">
              {areas.map((area) => (
                <li key={area.label}>
                  <Link to={area.pages[0]?.to ?? '/'} aria-current={area === shown ? 'true' : undefined}>
                    {area.label}
                  </Link>
                </li>
              ))}
            </ul>
          </nav>
          <div className="cb-head-search">{search}</div>
          {account}
        </div>
        <div className="cb-water-line">
          {client ? <div className="cb-client">{client}</div> : null}
          {shown ? (
            <nav aria-label={shown.label} className="cb-wide-only">
              <Pages area={shown} />
            </nav>
          ) : null}
        </div>
      </header>
      <Drawer title="Menu" placement="left" size={280} open={open} onClose={close}>
        <nav aria-label="Main">
          {areas.map((area) => (
            <section key={area.label} aria-label={area.label} className="cb-menu-area">
              <h2>{area.label}</h2>
              <Pages area={area} onChoose={close} />
            </section>
          ))}
        </nav>
      </Drawer>
      <main id="content" className="cb-content" tabIndex={-1}>
        {children}
      </main>
    </div>
  )
}
