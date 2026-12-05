import { defineConfig } from 'vite';

export default defineConfig({
  build: {
    outDir: 'dist',
    emptyOutDir: true,
    sourcemap: false,
    rollupOptions: {
      external: ['@capacitor/core', '@capacitor-community/media', '@capacitor-community/sqlite', '@capacitor/filesystem']
    }
  }
});
