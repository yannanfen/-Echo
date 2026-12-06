import { request } from './http'

export type UploadStatus = 'NEW' | 'RESUMABLE' | 'DEDUP'

export interface InitCmd {
  filename: string
  size: number
  sha256?: string | null
  chunkSize?: number | null
}

export interface InitResult {
  sessionId: string | null
  status: UploadStatus
  totalChunks: number
  chunkSize: number
  received: number[]
  missing: number[]
  assetId: string | null
}

export interface ResumeInfo {
  sessionId: string
  filename: string
  size: number
  totalChunks: number
  chunkSize: number
  received: number[]
  missing: number[]
}

export interface CompleteResult {
  assetId: string
  sha256: string
  size: number
  dedup: boolean
}

export function initUpload(cmd: InitCmd): Promise<InitResult> {
  return request<InitResult>('/api/uploads', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(cmd)
  })
}

/** 直接发原始字节，不走 multipart——大文件少一层封装，浏览器也少一次拷贝。 */
export function putChunk(sessionId: string, index: number, piece: Blob): Promise<null> {
  return request<null>(`/api/uploads/${sessionId}/chunks/${index}`, {
    method: 'PUT',
    headers: { 'Content-Type': 'application/octet-stream' },
    body: piece
  })
}

export function completeUpload(sessionId: string): Promise<CompleteResult> {
  return request<CompleteResult>(`/api/uploads/${sessionId}/complete`, { method: 'POST' })
}

export function resumeUpload(sessionId: string): Promise<ResumeInfo> {
  return request<ResumeInfo>(`/api/uploads/${sessionId}`)
}

/** 只在文件不超过 64MB 时算整文件哈希：浏览器 WebCrypto 不支持流式，超大文件由服务端合并时算。 */
const HASH_LIMIT = 64 * 1024 * 1024

export async function sha256Of(file: File): Promise<string | null> {
  if (file.size > HASH_LIMIT) {
    return null
  }
  const buf = await file.arrayBuffer()
  const digest = await crypto.subtle.digest('SHA-256', buf)
  return Array.from(new Uint8Array(digest))
    .map((b) => b.toString(16).padStart(2, '0'))
    .join('')
}