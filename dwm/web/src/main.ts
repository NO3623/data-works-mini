import { createApp } from 'vue'
import { createPinia } from 'pinia'
import ElementPlus from 'element-plus'
import zhCn from 'element-plus/es/locale/lang/zh-cn'
import 'element-plus/dist/index.css'
import '@/styles/global.css'
import App from '@/App.vue'
import router from '@/router'
import { setUnauthorizedHandler } from '@/utils/http'
import { useUserStore } from '@/stores/user'

const app = createApp(App)
const pinia = createPinia()

app.use(pinia)
app.use(router)
app.use(ElementPlus, { locale: zhCn })

// 会话过期（401）统一处理：清空用户状态并跳回登录页
setUnauthorizedHandler(() => {
  const userStore = useUserStore(pinia)
  userStore.clear()
  const current = router.currentRoute.value
  if (current.path !== '/login') {
    void router.replace({
      path: '/login',
      query: current.fullPath && current.fullPath !== '/' ? { redirect: current.fullPath } : {},
    })
  }
})

app.mount('#app')
