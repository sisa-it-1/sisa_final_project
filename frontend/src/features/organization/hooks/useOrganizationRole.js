import { useQuery } from "@tanstack/react-query"
import { useOutletContext } from "react-router"
import { protectedApi } from "@/api/protectedApi"
import { myTenantsQueryOptions } from "../api/myTenantsQuery"

export function useOrganizationRole() {
  const { userId, tenantId } = useOutletContext()
  const memberships = useQuery(myTenantsQueryOptions(protectedApi, userId))
  return { ...memberships, role: memberships.data?.find(tenant => tenant.tenantId === tenantId)?.role }
}
