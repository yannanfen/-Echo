/** 统一请求封装：后端所有接口都返回 { code, message, data, traceId }。 */
export interface ApiEnvelope<T> {
  code: number
  message: string
  data: T
  traceId?: string
}

export class ApiError extends Error {
  constructor(
    readonly code: number,
    message: string,
    readonly traceId?: string
  ) {
    super(message)
    this.name = 'ApiError'
  }
}

export async function request<T>(path: string, init?: RequestInit): Promise<T> {
  const resp = await fetch(path, init)
  let body: ApiEnvelope<T> | null = null
  try {
    body = (await resp.json()) as ApiEnvelope<T>
  } catch {
    throw new ApiError(-1, `服务返回了非 JSON（HTTP ${resp.status}）`)
  }
  if (!body) {
    throw new ApiError(-1, `空响应（HTTP ${resp.status}）`)
  }
  if (body.code !== 0) {
    throw new ApiError(body.code, body.message || `请求失败（HTTP ${resp.status}）`, body.traceId)
  }
  return body.data
}