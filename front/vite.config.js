import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';

// 开发期：前端跑在 5173，接口用代理转给 Spring Boot（10010），避免依赖 CORS。
// 请求路径保持 /api/chat，与后端 context-path 一致，不需要 rewrite。
export default defineConfig({
  plugins: [react()],
  server: {
    // 显式绑定 IPv4：默认只监听 ::1，直接输 127.0.0.1:5173 会连不上
    host: '127.0.0.1',
    port: 5173,
    proxy: {
      '/api': {
        target: 'http://127.0.0.1:10010',
        changeOrigin: true,
      },
    },
  },
});
