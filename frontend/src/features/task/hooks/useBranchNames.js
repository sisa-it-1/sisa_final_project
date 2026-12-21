import { useQuery } from "@tanstack/react-query"
import { protectedApi } from "@/api/protectedApi"
import { activeBranchOptions } from "@/features/organization/api/organizationQueries"

// 既存の店舗一覧 API（GET /branches、利用者と会社ごとのキー）から店舗名を引く。
// 取得できない店舗（読み込み中・失敗・一覧にない店舗）は null を返し、画面側で ID 表示に戻す
export function useBranchNames(context) {
  const query = useQuery(activeBranchOptions(protectedApi, context))
  const names = new Map((query.data ?? []).map(branch => [branch.id, branch.name]))
  return branchId => (branchId == null ? null : names.get(String(branchId)) ?? null)
}
