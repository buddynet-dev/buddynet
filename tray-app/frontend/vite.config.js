import { defineConfig } from 'vite'
import react, { reactCompilerPreset } from '@vitejs/plugin-react'
import babel from '@rolldown/plugin-babel'

// https://vite.dev/config/
export default defineConfig({
  plugins: [
    react(),
    babel({ presets: [reactCompilerPreset()] })
  ],
  server: {
    port: 8081,
    strictPort: false, // if 8081 is taken, vite picks the next available
  },
  build: {
    outDir: "../src/main/resources/static/",
    emptyOutDir: true,
  }
})
