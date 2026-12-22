import type { CsActionCard } from '@/features/cs/types'

/**
 * 将后端返回的纯业务语义实体映射为站内前端路由路径。
 *
 * @param card 后端返回的业务跳转卡片对象
 * @returns 对应的 Vue Router 站内路径
 */
export function resolveActionCardPath(card: CsActionCard): string {
  // 1. 按业务实体类型映射到前端固定路由，避免后端耦合前端 URL 结构。
  switch (card.type) {
    case 'ACTIVITY':
      return `/activity/${encodeURIComponent(card.id)}`
    case 'PAYMENT_PRODUCT':
      return '/payment'
    case 'ORDER':
      return '/orders'
  }
}

/**
 * 返回业务卡片对应的操作按钮文案。
 *
 * @param type 业务实体类型
 * @returns 按钮展示文本
 */
export function resolveActionCardCta(type: CsActionCard['type']): string {
  switch (type) {
    case 'ACTIVITY':
      return '查看场次'
    case 'PAYMENT_PRODUCT':
      return '前往购票'
    case 'ORDER':
      return '查看订单'
  }
}
