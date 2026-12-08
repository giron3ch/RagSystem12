import { defineConfig } from 'vite';
import vue from '@vitejs/plugin-vue';

export default defineConfig({
  plugins: [vue()],
  server: {
    port: 5173,
    strictPort: true,
    proxy: { '/api': 'http://127.0.0.1:8088' },
  },
  preview: {
    port: 4173,
    strictPort: true,
    proxy: { '/api': 'http://127.0.0.1:8088' },
  },
  build: {
    rollupOptions: {
      output: {
        manualChunks(id) {
          const module = id.replaceAll('\\', '/');
          if (
            module.includes('/node_modules/echarts/') ||
            module.includes('/node_modules/zrender/')
          )
            return 'charts';
          if (
            module.includes('/node_modules/element-plus/') ||
            module.includes('/node_modules/@element-plus/')
          )
            return 'element';
          if (
            module.includes('/node_modules/vue/') ||
            module.includes('/node_modules/@vue/') ||
            module.includes('/node_modules/vue-router/')
          )
            return 'vue';
        },
      },
    },
  },
});
