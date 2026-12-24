import type { ThemeConfig } from 'antd'

export const color = {
  canvas: '#F3F7F7',
  surface: '#FFFFFF',
  ink: '#13282D',
  muted: '#4F6469',
  line: '#D2DEE0',
  edge: '#788E94',
  primary: '#0B5D6B',
  primaryDeep: '#08434E',
  primaryTint: '#E4F0F1',
  good: '#1F6B45',
  warn: '#A34A00',
  danger: '#B3261E',
  dangerDeep: '#8C1C16',
}

type ColorName = keyof typeof color

export const TEXT_ON_GROUND: [text: ColorName, ground: ColorName][] = [
  ...(['ink', 'muted', 'primary', 'good', 'warn', 'danger'] as const).flatMap((text) =>
    (['canvas', 'surface', 'primaryTint'] as const).map((ground): [ColorName, ColorName] => [text, ground]),
  ),
  ['surface', 'primary'],
  ['surface', 'primaryDeep'],
  ['surface', 'danger'],
  ['surface', 'dangerDeep'],
]

const text = { small: 13, base: 14, lead: 16, title: 20, figure: 28 }
const space = { 1: 4, 2: 8, 3: 12, 4: 16, 5: 24, 6: 40 }
const layer = { head: 10, skip: 1100 }
const FLOAT = '0 6px 20px rgb(19 40 45 / 0.16)'
const SANS = "'Source Sans 3', 'Source stand-in', 'Noto Sans Arabic', 'Noto Sans Thai', sans-serif"

export const HEADER_HEIGHT = 88

function kebab(name: string) {
  return name.replace(/[A-Z]/g, (letter) => `-${letter.toLowerCase()}`)
}

export const themeVariables = `:root{${[
  ...Object.entries(color).map(([name, value]) => `--cb-${kebab(name)}:${value}`),
  ...Object.entries(text).map(([name, value]) => `--cb-text-${name}:${String(value)}px`),
  ...Object.entries(space).map(([name, value]) => `--cb-space-${name}:${String(value)}px`),
  ...Object.entries(layer).map(([name, value]) => `--cb-layer-${name}:${String(value)}`),
  `--cb-header:${String(HEADER_HEIGHT)}px`,
  `--cb-sans:${SANS}`,
].join(';')}}`

export function antTheme(motion: boolean): ThemeConfig {
  return {
    token: {
      motion,
      motionDurationFast: '0.1s',
      motionDurationMid: '0.15s',
      motionDurationSlow: '0.2s',
      fontFamily: SANS,
      fontSize: text.base,
      fontSizeSM: text.small,
      fontSizeLG: text.lead,
      fontSizeXL: text.title,
      fontWeightStrong: 600,
      borderRadius: 4,
      borderRadiusSM: 4,
      borderRadiusLG: 8,
      boxShadow: FLOAT,
      boxShadowSecondary: FLOAT,
      colorPrimary: color.primary,
      colorPrimaryHover: color.primaryDeep,
      colorPrimaryActive: color.primaryDeep,
      colorPrimaryBg: color.primaryTint,
      colorPrimaryBgHover: color.primaryTint,
      colorInfo: color.primary,
      colorLink: color.primary,
      colorLinkHover: color.primaryDeep,
      colorLinkActive: color.primaryDeep,
      colorSuccess: color.good,
      colorWarning: color.warn,
      colorError: color.danger,
      colorErrorHover: color.dangerDeep,
      colorErrorActive: color.dangerDeep,
      colorErrorText: color.danger,
      colorText: color.ink,
      colorTextHeading: color.ink,
      colorTextSecondary: color.muted,
      colorTextTertiary: color.muted,
      colorTextDescription: color.muted,
      colorTextPlaceholder: color.muted,
      colorIcon: color.muted,
      colorBgLayout: color.canvas,
      colorBgContainer: color.surface,
      colorBorder: color.edge,
      colorBorderSecondary: color.line,
      colorSplit: color.line,
    },
    components: {
      Button: { fontWeight: 600, primaryShadow: 'none', defaultShadow: 'none', dangerShadow: 'none' },
      Form: { itemMarginBottom: 32 },
      Input: { activeShadow: 'none' },
      Select: { activeOutlineColor: color.line },
      Table: {
        borderColor: color.line,
        headerBg: color.canvas,
        headerColor: color.muted,
        headerBorderRadius: 0,
        headerSplitColor: 'transparent',
        headerSortActiveBg: color.canvas,
        headerSortHoverBg: color.primaryTint,
        bodySortBg: color.surface,
        rowHoverBg: color.canvas,
        rowSelectedBg: color.primaryTint,
        rowSelectedHoverBg: color.primaryTint,
        cellPaddingBlockSM: 6,
        cellPaddingInlineSM: space[3],
      },
    },
  }
}
