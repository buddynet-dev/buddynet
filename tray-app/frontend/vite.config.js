import process from 'node:process'
import { defineConfig, loadEnv } from 'vite'
import react, { reactCompilerPreset } from '@vitejs/plugin-react'
import babel from '@rolldown/plugin-babel'

// https://vite.dev/config/
export default defineConfig(({ mode }) => ({
  plugins: [
    react(),
    babel({ presets: [reactCompilerPreset()] })
  ],
  server: {
    port: 8081,
    strictPort: false, // if 8081 is taken, vite picks the next available
    // Send API calls to the tray app backend, so the browser sees one origin.
    proxy: {
      '^/(jobs|local-files|nodes|node|registry|worker|settings)(/|$)':
        loadEnv(mode, process.cwd(), 'BACKEND_').BACKEND_URL || 'http://localhost:8080',
    },
  },
  build: {
    outDir: "../src/main/resources/static/",
    emptyOutDir: true,
  }
}))
