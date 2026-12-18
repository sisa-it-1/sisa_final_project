import { useQuery } from "@tanstack/react-query"
import { useOutletContext } from "react-router"
import { protectedApi } from "@/api/protectedApi"
import { activeBranchOptions } from "../api/organizationQueries"

export function useActiveBranches() {
  const context = useOutletContext()
  return useQuery(activeBranchOptions(protectedApi, context))
}
