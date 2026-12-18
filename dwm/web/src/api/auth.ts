import type {
  AuthResponse,
  ChangePasswordPayload,
  LoginPayload,
  RegisterPayload,
} from '@/types/api'
import { get, post } from '@/utils/http'

/** POST /auth/register（可能被服务端关闭，返回 403）。注册不建立登录会话。 */
export function register(payload: RegisterPayload): Promise<AuthResponse> {
  return post<AuthResponse>('/auth/register', payload, { skipAuthRedirect: true })
}

/** POST /auth/login，成功后服务端通过 HttpOnly Cookie 建立会话。 */
export function login(payload: LoginPayload): Promise<AuthResponse> {
  return post<AuthResponse>('/auth/login', payload, { skipAuthRedirect: true })
}

/** GET /auth/me（401 由路由守卫统一处理，不触发全局跳转）。 */
export function me(): Promise<AuthResponse> {
  return get<AuthResponse>('/auth/me', { skipAuthRedirect: true })
}

/** POST /auth/password 修改当前用户密码。 */
export function changePassword(payload: ChangePasswordPayload): Promise<null> {
  return post<null>('/auth/password', payload)
}

/** POST /auth/logout 注销会话。 */
export function logout(): Promise<null> {
  return post<null>('/auth/logout', undefined, { skipAuthRedirect: true })
}
