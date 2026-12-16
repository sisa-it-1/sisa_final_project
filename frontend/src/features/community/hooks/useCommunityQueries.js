import { useQuery } from "@tanstack/react-query"
import { useSearchParams } from "react-router"
import { fetchMockBoards } from "../mocks/communityMock"

// ?mock=empty / ?mock=error を読む（仮データ確認用）
function useMockMode() {
  const [searchParams] = useSearchParams()
  return searchParams.get("mock")
}

export function useBoards() {
  const mode = useMockMode()
  return useQuery({
    queryKey: ["community", "boards", mode],
    queryFn: () => fetchMockBoards(mode),
  })
}