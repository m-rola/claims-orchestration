import { defineConfig } from 'vite';

// Relative paths, so the built page works from any folder or sub-path.
export default defineConfig({
  base: './',
  build: { chunkSizeWarningLimit: 1200 },
});
