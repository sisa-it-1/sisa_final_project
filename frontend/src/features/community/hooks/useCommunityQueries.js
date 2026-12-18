import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query"
import { useAuth } from "@/features/auth/hooks/useAuth"
import { useCommunityApi } from "../api/communityApi"

export const POST_PAGE_SIZE = 10

// 使う API と Query のキーの先頭。キーは利用者ごとに分ける
// 画面で会社 ID が取れるようになったら、ここに会社 ID も入れる
function useCommunity() {
  const { user } = useAuth()
  const { api, mode } = useCommunityApi()
  return { api, base: ["community", user?.userId ?? null, mode] }
}

export function useBoards() {
  const { api, base } = useCommunity()
  return useQuery({
    queryKey: [...base, "boards"],
    queryFn: ({ signal }) => api.fetchBoards({ signal }),
  })
}

export function useBoard(boardId) {
  const { api, base } = useCommunity()
  return useQuery({
    queryKey: [...base, "board", boardId],
    queryFn: ({ signal }) => api.fetchBoard(boardId, { signal }),
  })
}

export function usePosts(boardId, page) {
  const { api, base } = useCommunity()
  return useQuery({
    queryKey: [...base, "posts", boardId, page],
    queryFn: ({ signal }) => api.fetchPosts(boardId, page, POST_PAGE_SIZE, { signal }),
  })
}

export function useCreatePost(boardId) {
  const { api, base } = useCommunity()
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: values => api.createPost(boardId, values),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: [...base, "posts", boardId] }),
  })
}

export function usePost(postId) {
  const { api, base } = useCommunity()
  return useQuery({
    queryKey: [...base, "post", postId],
    queryFn: ({ signal }) => api.fetchPost(postId, { signal }),
  })
}

export function useUpdatePost(postId) {
  const { api, base } = useCommunity()
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: values => api.updatePost(postId, values),
    onSuccess: post => {
      queryClient.setQueryData([...base, "post", postId], post)
      queryClient.invalidateQueries({ queryKey: [...base, "posts", post.boardId] })
    },
  })
}

export function useDeletePost(postId) {
  const { api, base } = useCommunity()
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: ({ version }) => api.deletePost(postId, version),
    onSuccess: (_, { boardId }) =>
      queryClient.invalidateQueries({ queryKey: [...base, "posts", boardId] }),
  })
}

export function useComments(postId) {
  const { api, base } = useCommunity()
  return useQuery({
    queryKey: [...base, "comments", postId],
    queryFn: ({ signal }) => api.fetchComments(postId, { signal }),
  })
}

export function useCreateComment(postId) {
  const { api, base } = useCommunity()
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: content => api.createComment(postId, content),
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: [...base, "comments", postId] })
      queryClient.invalidateQueries({ queryKey: [...base, "posts"] })
    },
  })
}

export function useUpdateComment(postId) {
  const { api, base } = useCommunity()
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: ({ commentId, content, version }) => api.updateComment(commentId, content, version),
    onSettled: () => queryClient.invalidateQueries({ queryKey: [...base, "comments", postId] }),
  })
}

export function useDeleteComment(postId) {
  const { api, base } = useCommunity()
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: ({ commentId, version }) => api.deleteComment(commentId, version),
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: [...base, "comments", postId] })
      queryClient.invalidateQueries({ queryKey: [...base, "posts"] })
    },
  })
}

export function useTranslatePost(postId) {
  const { api } = useCommunity()
  return useMutation({
    mutationFn: targetLanguage => api.translatePost(postId, targetLanguage),
  })
}

export function useTranslateComment(commentId) {
  const { api } = useCommunity()
  return useMutation({
    mutationFn: targetLanguage => api.translateComment(commentId, targetLanguage),
  })
}