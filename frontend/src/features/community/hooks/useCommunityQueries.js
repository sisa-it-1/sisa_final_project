import { useQuery } from "@tanstack/react-query"
import { useSearchParams } from "react-router"
import { fetchMockBoard, fetchMockBoards, fetchMockPosts } from "../mocks/communityMock"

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

export const POST_PAGE_SIZE = 10

export function useBoard(boardId) {
  const mode = useMockMode()
  return useQuery({
    queryKey: ["community", "board", boardId, mode],
    queryFn: () => fetchMockBoard(boardId, mode),
  })
}

export function usePosts(boardId, page) {
  const mode = useMockMode()
  return useQuery({
    queryKey: ["community", "posts", boardId, page, mode],
    queryFn: () => fetchMockPosts(boardId, page, POST_PAGE_SIZE, mode),
  })
}