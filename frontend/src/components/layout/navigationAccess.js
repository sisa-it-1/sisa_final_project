// メニュー表示の方針。サーバー認可の代わりではなく、使えないと確定した導線を出さないためだけに使う。
// 根拠 (backend の実装):
// - /tasks: TaskActorResolver が会社権限 HQ_ADMIN 以外を TASK_ACCESS_DENIED にする
// - /organization/members, /organization/invitations: MEMBER は店舗の MANAGER 権限で利用できるが、
//   既存 API では店舗権限を共通レイアウトから確認できないため MEMBER には表示したままにする
// - それ以外の会社メニューは requireTenant (有効な所属) で利用できる
const ACCOUNT_PATHS = new Set(["/app", "/tenants/select"])
const HQ_ADMIN_ONLY_PATHS = new Set(["/tasks"])

export function navigationAccess(to) {
  if (ACCOUNT_PATHS.has(to)) return { tenant: false, tenantRole: null }
  return { tenant: true, tenantRole: HQ_ADMIN_ONLY_PATHS.has(to) ? "HQ_ADMIN" : null }
}

// tenantRole は確定した会社権限だけを受け取る。読込中・取得失敗は null とし、HQ_ADMIN 専用メニューを出さない
export function filterNavigation(navigation, { tenantSelected, tenantRole }) {
  return navigation.filter(item => {
    const access = navigationAccess(item.to)
    if (!access.tenant) return true
    if (!tenantSelected) return false
    return access.tenantRole === null || access.tenantRole === tenantRole
  })
}
