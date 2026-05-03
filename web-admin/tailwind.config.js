/** @type {import('tailwindcss').Config} */
export default {
  content: ['./index.html', './src/**/*.{js,jsx}'],
  theme: {
    extend: {
      colors: {
        base:    '#0d0d16',
        surface: '#111122',
        card:    '#16162a',
        border:  '#2a2a4a',
        accent:  '#7c83fd',
        'accent-dim': '#5e65d4',
        muted:   '#8585aa',
        success: '#22c55e',
        warning: '#f59e0b',
        danger:  '#ef4444',
      },
      fontFamily: {
        sans: ['Inter', 'system-ui', 'sans-serif'],
      },
    },
  },
  plugins: [],
}
