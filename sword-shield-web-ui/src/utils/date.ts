/** 本届杭州大会统一展示时区。 */
export const CONFERENCE_TIME_ZONE = 'Asia/Shanghai'

/** 日期时间格式化器（YYYY/MM/DD HH:mm）。 */
const dateTimeFormatter = new Intl.DateTimeFormat('zh-CN', {
  timeZone: CONFERENCE_TIME_ZONE,
  year: 'numeric',
  month: '2-digit',
  day: '2-digit',
  hour: '2-digit',
  minute: '2-digit',
  hour12: false,
})

/** 日期格式化器（YYYY/MM/DD）。 */
const dateFormatter = new Intl.DateTimeFormat('zh-CN', {
  timeZone: CONFERENCE_TIME_ZONE,
  year: 'numeric',
  month: '2-digit',
  day: '2-digit',
})

/** 时间格式化器（HH:mm）。 */
const timeFormatter = new Intl.DateTimeFormat('zh-CN', {
  timeZone: CONFERENCE_TIME_ZONE,
  hour: '2-digit',
  minute: '2-digit',
  hour12: false,
})
// 复用模块级 Intl.DateTimeFormat 实例，避免列表渲染每行重复构造格式化器。

/**
 * 解析输入值并校验是否为有效时间。
 *
 * @param value ISO 时间字符串、时间戳或 Date 对象
 * @returns 有效 Date 对象；缺失或非法时返回 null
 */
function parseValidDate(value?: string | number | Date | null): Date | null {
  if (value === undefined || value === null || value === '') return null
  const date = value instanceof Date ? value : new Date(value)
  return Number.isNaN(date.getTime()) ? null : date
}

/**
 * 按大会时区格式化日期时间（如 2026/12/22 14:30）。
 *
 * @param value ISO 时间字符串、时间戳或 Date 对象
 * @param fallback 缺失或非法时间时的占位文案，默认 `'—'`
 * @returns 格式化后的大会当地时间字符串
 */
export function formatDateTime(value?: string | number | Date | null, fallback = '—'): string {
  // 1. 解析并校验输入时间。
  const date = parseValidDate(value)
  if (!date) return fallback

  // 2. 显式按大会时区格式化，不依赖浏览器本地时区。
  return dateTimeFormatter.format(date)
}

/**
 * 按大会时区格式化日期（如 2026/12/22）。
 *
 * @param value ISO 时间字符串、时间戳或 Date 对象
 * @param fallback 缺失或非法时间时的占位文案，默认 `'—'`
 * @returns 格式化后的大会当地日期字符串
 */
export function formatDate(value?: string | number | Date | null, fallback = '—'): string {
  const date = parseValidDate(value)
  return date ? dateFormatter.format(date) : fallback
}

/**
 * 按大会时区格式化时分（如 14:30）。
 *
 * @param value ISO 时间字符串、时间戳或 Date 对象
 * @param fallback 缺失或非法时间时的占位文案，默认 `'—'`
 * @returns 格式化后的大会当地时间字符串
 */
export function formatTime(value?: string | number | Date | null, fallback = '—'): string {
  const date = parseValidDate(value)
  return date ? timeFormatter.format(date) : fallback
}
