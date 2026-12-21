// 共通レイアウトに表示する「現在の会社・所属」モデル。
// 根拠は認証済みの user / scope / tenantId と、同じ userId・tenantId をキーに持つ既存クエリだけ。
// 店舗ごとの権限 (MANAGER / STAFF) は既存 API の /tenants/me と /branches では返らないため推測しない。

export const TENANT_ROLES = ["HQ_ADMIN", "MEMBER"]

// MEMBER は会社権限であり、店舗の STAFF を意味しない。enum の原文は画面に出さない
export function tenantRoleLabelKey(role) {
  return TENANT_ROLES.includes(role) ? `layout.context.role.${role}` : "layout.context.role.unknown"
}

function queryState(query) {
  if (!query || query.status === "pending" || (query.status === "error" && query.isFetching)) return "loading"
  return query.status === "error" ? "error" : "ready"
}

const NO_TENANT = Object.freeze({ state: "none", name: null, role: null })
const IDLE_BRANCHES = Object.freeze({ state: "idle", coverage: null, names: [] })

export function currentContextModel({ user, scope, tenantId, tenants, branches }) {
  const userName = user?.displayName || null
  if (!user || scope !== "TENANT" || tenantId == null) {
    return { userName, tenantSelected: false, tenant: NO_TENANT, branches: IDLE_BRANCHES, tenantRole: null }
  }

  let tenant
  const tenantsState = queryState(tenants)
  if (tenantsState !== "ready") tenant = { state: tenantsState, name: null, role: null }
  else {
    // 先頭の会社や以前の会社で代用しない。認証済み tenantId と一致する行だけを使う
    const found = Array.isArray(tenants.data) ? tenants.data.find(item => item.tenantId === tenantId) : undefined
    tenant = found
      ? { state: "ready", name: found.name, role: TENANT_ROLES.includes(found.role) ? found.role : null }
      : { state: "missing", name: null, role: null }
  }

  let branchModel = IDLE_BRANCHES
  if (tenant.state === "ready" && tenant.role) {
    const branchesState = queryState(branches)
    // 本部管理者の /branches は管理対象の全店舗で、所属店舗ではない
    const coverage = tenant.role === "HQ_ADMIN" ? "managed" : "member"
    branchModel = branchesState === "ready"
      ? { state: "ready", coverage, names: (Array.isArray(branches.data) ? branches.data : []).map(branch => branch.name) }
      : { state: branchesState, coverage, names: [] }
  }

  return {
    userName,
    tenantSelected: true,
    tenant,
    branches: branchModel,
    // 会社権限が確定したときだけナビゲーションの権限判定に使う
    tenantRole: tenant.state === "ready" ? tenant.role : null,
  }
}
