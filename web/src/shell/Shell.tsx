import { Layout, Menu, Typography } from 'antd'
import { Link, Outlet, useLocation } from 'react-router'
import './shell.css'

const PAGES = [{ key: '/system-check', label: <Link to="/system-check">System check</Link> }]

export function Shell() {
  const { pathname } = useLocation()
  return (
    <Layout style={{ minHeight: '100vh' }}>
      <a className="skip-link" href="#content">
        Skip to content
      </a>
      <Layout.Sider theme="light" breakpoint="lg" collapsedWidth={0} zeroWidthTriggerStyle={{ top: 12 }}>
        <nav aria-label="Main">
          <Menu mode="inline" selectedKeys={[pathname]} items={PAGES} />
        </nav>
      </Layout.Sider>
      <Layout>
        <Layout.Header style={{ background: '#ffffff' }}>
          <Typography.Text strong>ClaimBuoy</Typography.Text>
        </Layout.Header>
        <Layout.Content id="content" tabIndex={-1} style={{ padding: 24 }}>
          <Outlet />
        </Layout.Content>
      </Layout>
    </Layout>
  )
}

export function PlainPage({ title, text }: { title: string; text: string }) {
  return (
    <>
      <Typography.Title level={1}>{title}</Typography.Title>
      <Typography.Paragraph>{text}</Typography.Paragraph>
    </>
  )
}
