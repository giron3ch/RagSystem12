import { createApp } from 'vue';
import ElementPlus from 'element-plus';
import zhCn from 'element-plus/es/locale/lang/zh-cn';
import 'element-plus/dist/index.css';
import './style.css';
import App from './App.vue';
import { router } from './router';
import { auth } from './auth';

window.addEventListener('rag-session-expired', () => {
  auth.clear();
  void router.replace('/login');
});

createApp(App).use(router).use(ElementPlus, { locale: zhCn }).mount('#app');
