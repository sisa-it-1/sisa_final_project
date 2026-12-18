import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query"
import { useSearchParams } from "react-router"
import { useAuth } from "@/features/auth/hooks/useAuth"
import { createMockComment, createMockPost, deleteMockComment, deleteMockPost, fetchMockBoard, fetchMockBoards, fetchMockComments, fetchMockPost, fetchMockPosts, translateMockComment, translateMockPost, updateMockComment, updateMockPost } from "../mocks/communityMock"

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

export function useCreatePost(boardId) {
  const mode = useMockMode()
  const { user } = useAuth()
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: values => createMockPost(
      boardId,
      values,
      { id: String(user.userId), displayName: user.displayName },
      mode,
    ),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: ["community", "posts", boardId] }),
  })
}

export function usePost(postId) {
  const mode = useMockMode()
  return useQuery({
    queryKey: ["community", "post", postId, mode],
    queryFn: () => fetchMockPost(postId, mode),
  })
}

export function useUpdatePost(postId) {
  const mode = useMockMode()
  const { user } = useAuth()
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: values => updateMockPost(postId, values, String(user.userId), mode),
    onSuccess: post => {
      queryClient.setQueryData(["community", "post", postId, mode], post)
      queryClient.invalidateQueries({ queryKey: ["community", "posts", post.boardId] })
    },
  })
}

export function useDeletePost(postId) {
  const mode = useMockMode()
  const { user } = useAuth()
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: ({ version }) => deleteMockPost(postId, version, String(user.userId), mode),
    onSuccess: (_, { boardId }) =>
      queryClient.invalidateQueries({ queryKey: ["community", "posts", boardId] }),
  })
}

export function useComments(postId) {
  const mode = useMockMode()
  return useQuery({
    queryKey: ["community", "comments", postId, mode],
    queryFn: () => fetchMockComments(postId, mode),
  })
}

export function useCreateComment(postId) {
  const mode = useMockMode()
  const { user } = useAuth()
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: content => createMockComment(
      postId,
      content,
      { id: String(user.userId), displayName: user.displayName },
      mode,
    ),
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: ["community", "comments", postId] })
      queryClient.invalidateQueries({ queryKey: ["community", "posts"] })
    },
  })
}

export function useUpdateComment(postId) {
  const mode = useMockMode()
  const { user } = useAuth()
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: ({ commentId, content, version }) =>
      updateMockComment(commentId, content, version, String(user.userId), mode),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: ["community", "comments", postId] }),
  })
}

export function useDeleteComment(postId) {
  const mode = useMockMode()
  const { user } = useAuth()
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: ({ commentId, version }) =>
      deleteMockComment(commentId, version, String(user.userId), mode),
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: ["community", "comments", postId] })
      queryClient.invalidateQueries({ queryKey: ["community", "posts"] })
    },
  })
}

export function useTranslatePost(postId) {
  const mode = useMockMode()
  return useMutation({
    mutationFn: targetLanguage => translateMockPost(postId, targetLanguage, mode),
  })
}

export function useTranslateComment(commentId) {
  const mode = useMockMode()
  return useMutation({
    mutationFn: targetLanguage => translateMockComment(commentId, targetLanguage, mode),
  })
}