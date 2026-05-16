import { defineConfig } from 'vitest/config'
import react from '@vitejs/plugin-react'

export default defineConfig({
  plugins: [react({
    babel: {
      presets: [['@babel/preset-react', { runtime: 'automatic' }]],
    },
  })],
  test: {
    environment: 'jsdom',
    globals: true,
  },
})
