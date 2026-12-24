import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';

const config = {
  plugins: [react()],
  server: {
    port: 5173,
  },
  test: {
    environment: 'jsdom',
    setupFiles: ['./tests/setup/setupTests.ts'],
    clearMocks: true,
    restoreMocks: true,
  },
};

export default defineConfig(config);
