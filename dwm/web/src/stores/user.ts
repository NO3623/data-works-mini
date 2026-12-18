import { computed, ref } from 'vue'
import { defineStore } from 'pinia'
import type { AuthResponse, LoginPayload, Principal, RegisterPayload } from '@/types/api'
import * as authApi from '@/api/auth'
import { resetCsrf } from '@/utils/http'
import { useTeamStore } from '@/stores/team'

export const useUserStore = defineStore('user', () => {
  const principal = ref<Principal | null>(null)
  const mustChangePassword = ref(false)
  const loaded = ref(false)
  let loadingPromise: Promise<void> | null = null

  const isAuthenticated = computed(() => principal.value !== null)
  const isAdmin = computed(() => (principal.value?.globalRole ?? '').toUpperCase() === 'ADMIN')
  const username = computed(() => principal.value?.username ?? '')
  const userId = computed(() => principal.value?.userId ?? null)

  function apply(response: AuthResponse): void {
    principal.value = response.principal
    mustChangePassword.value = response.mustChangePassword
    loaded.value = true
  }

  function clear(): void {
    principal.value = null
    mustChangePassword.value = false
    loaded.value = true
  }

  /** 首次进入应用时调用 /auth/me 恢复会话；401 视为未登录。 */
  async function ensureLoaded(): Promise<void> {
    if (loaded.value) return
    if (!loadingPromise) {
      loadingPromise = (async () => {
        try {
          apply(await authApi.me())
        } catch {
          clear()
        } finally {
          loadingPromise = null
        }
      })()
    }
    await loadingPromise
  }

  async function reload(): Promise<void> {
    apply(await authApi.me())
  }

  async function login(payload: LoginPayload): Promise<AuthResponse> {
    const response = await authApi.login(payload)
    // 登录会轮换 session，旧 CSRF 令牌失效
    resetCsrf()
    apply(response)
    return response
  }

  async function register(payload: RegisterPayload): Promise<AuthResponse> {
    const response = await authApi.register(payload)
    resetCsrf()
    return response
  }

  async function logout(): Promise<void> {
    try {
      await authApi.logout()
    } finally {
      resetCsrf()
      clear()
      const team = useTeamStore()
      team.reset()
    }
  }

  async function changePassword(oldPassword: string, newPassword: string): Promise<void> {
    await authApi.changePassword({ oldPassword, newPassword })
    mustChangePassword.value = false
  }

  return {
    principal,
    mustChangePassword,
    loaded,
    isAuthenticated,
    isAdmin,
    username,
    userId,
    ensureLoaded,
    reload,
    login,
    register,
    logout,
    changePassword,
    clear,
  }
})
