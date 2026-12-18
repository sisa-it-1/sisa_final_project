import { useSearchParams } from "react-router"
import { protectedApi } from "@/api/protectedApi"
import { useAuth } from "@/features/auth/hooks/useAuth"
import { createCommunityApi } from "./communityApiClient"
import { createMockCommunityApi } from "./mockCommunityApi"

// 開発サーバーで VITE_COMMUNITY_API_MODE=mock のときだけ仮データを使う。ビルドでは常に実 API
// 実 API でエラーが起きても仮データには切り替えない
export const usesMockData =
  import.meta.env.DEV && import.meta.env.VITE_COMMUNITY_API_MODE === "mock"

const realApi = createCommunityApi(protectedApi)

// 画面が使う API を返す。mode は仮データの確認用（?mock=empty / ?mock=error）
export function useCommunityApi() {
  const [searchParams] = useSearchParams()
  const { user } = useAuth()
  if (!usesMockData) return { api: realApi, mode: null }
  const mode = searchParams.get("mock")
  return { api: createMockCommunityApi({ mode, user }), mode }
}