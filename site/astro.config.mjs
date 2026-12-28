import starlight from '@astrojs/starlight'
import { defineConfig } from 'astro/config'

export default defineConfig({
  site: 'https://ashrafulsh.github.io',
  base: '/claimbuoy-rcm',
  cacheDir: '.cache/astro',
  outDir: 'dist',
  publicDir: '.cache/public',
  integrations: [
    starlight({
      title: 'ClaimBuoy RCM',
      description: 'From a finished patient visit to money that reconciles to the cent.',
      favicon: '/favicon.svg',
      customCss: ['./src/site.css'],
      components: { Head: './src/Head.astro' },
      social: [{ icon: 'github', label: 'Source code', href: 'https://github.com/ashrafulsh/claimbuoy-rcm' }],
      sidebar: [
        { label: 'Start', items: ['start', 'changelog'] },
        { label: 'How it works', items: ['price', 'eligibility', 'charges', 'rules', 'claims', 'rejected-or-denied', 'when-nobody-answers', 'how-an-835-adds-up', 'what-posts-where', 'when-a-payer-takes-money-back', 'ledger'] },
        { label: 'Architecture', items: ['architecture/containers', 'architecture/messages', 'design', { label: 'Decisions', items: [{ autogenerate: { directory: 'adr' } }] }] },
        { label: 'Security', items: [{ autogenerate: { directory: 'security' } }] },
        { label: 'Operation', items: [{ autogenerate: { directory: 'runbooks' } }] },
        { label: 'Licences', items: [{ autogenerate: { directory: 'licensing' } }] },
      ],
    }),
  ],
})
