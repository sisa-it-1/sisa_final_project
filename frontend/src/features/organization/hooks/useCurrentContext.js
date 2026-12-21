import { useQuery } from "@tanstack/react-query"
import { protectedApi } from "@/api/protectedApi"
import { useAuth } from "@/features/auth/hooks/useAuth"
import { myTenantsQueryOptions } from "../api/myTenantsQuery"
import { activeBranchOptions } from "../api/organizationQueries"
import { currentContextModel } from "../lib/currentContext"

const NO_RETRY_STATUSES = [401, 403, 404, 429]

// AppLayout は TenantRequired より上にあるため outlet context ではなく、認証済みの文脈を直接使う。
// 既存のクエリキー (userId・tenantId を含む) を再利用し、会社切替時の破棄は認証側の既存ルールに任せる。
export function useCurrentContext() {
  const { user, scope, tenantId } = useAuth()
  const userId = user?.userId ?? null
  const selected = userId != null && scope === "TENANT" && tenantId != null
  const context = { userId, tenantId: selected ? tenantId : null }

  const tenantsOptions = myTenantsQueryOptions(protectedApi, userId)
  const tenants = useQuery({ ...tenantsOptions, enabled: selected })
  const branches = useQuery(activeBranchOptions(protectedApi, context))
  const model = currentContextModel({ user, scope, tenantId, tenants, branches })

  // 既存の OrganizationQueryState と同じく、再試行しても結果が変わらない応答では再試行を出さない
  const failed = [tenants, branches].filter(query => query.isError)
  const canRetry = failed.length > 0 && failed.every(query => !NO_RETRY_STATUSES.includes(query.error?.status))
  function retry() {
    for (const query of failed) query.refetch({ cancelRefetch: false })
  }

  return { ...model, canRetry, retry }
}
