// The day-sheet design: ink on paper in light, charcoal in dark. One green, one yellow.
export const lightColors = {
  bg: '#fcfcfa',
  text: '#1c1b17',
  dim: '#6b6659',
  border: '#e6e2d6',
  accent: '#1c1b17',
  onAccent: '#fcfcfa',
  done: '#1e7a46',
  danger: '#b3261e',
  highlight: '#f6df8a',
  highlightInk: '#1c1b17',
};

export type TodayColors = typeof lightColors;

export const darkColors: TodayColors = {
  bg: '#131311',
  text: '#f0eee4',
  dim: '#a8a294',
  border: '#2f2e29',
  accent: '#f0eee4',
  onAccent: '#131311',
  done: '#63c98d',
  danger: '#f28b82',
  highlight: '#5c4d12',
  highlightInk: '#f7ecc8',
};

// File names in modules/today-widget/android/src/main/assets/fonts
export const fonts = {
  serif: 'Newsreader-Medium',
  serifItalic: 'Newsreader-MediumItalic',
  sans: 'IBMPlexSans-Regular',
  sansMedium: 'IBMPlexSans-Medium',
  sansSemiBold: 'IBMPlexSans-SemiBold',
  mono: 'IBMPlexMono-Medium',
};
