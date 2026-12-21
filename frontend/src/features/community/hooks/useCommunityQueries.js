import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query"
import { useState } from "react"
import { ApiError } from "@/api/errors"
import { useAuth } from "@/features/auth/hooks/useAuth"
import { useCommunityApi } from "../api/communityApi"
import { communityContext, isSameContext, resultInContext } from "../lib/communityContext"
import { createTranslationGate } from "../lib/translationView"

export const POST_PAGE_SIZE = 10

// 使う API と Query のキーの先頭。キーは利用者と会社ごとに分ける
// 会社が決まる前（ready が false）は API を呼ばない
function useCommunity() {
  const auth = useAuth()
  const { api, mode } = useCommunityApi()
  const { ready, base } = communityContext(auth, mode)
  return { api, base, ready }
}

// 会社が決まっていないときに書き込みや翻訳を始めないための確認
function requireReady(ready) {
  if (!ready) throw new ApiError("busy")
}

export function useBoards() {
  const { api, base, ready } = useCommunity()
  return useQuery({
    queryKey: [...base, "boards"],
    queryFn: ({ signal }) => api.fetchBoards({ signal }),
    enabled: ready,
  })
}

export function useBoard(boardId) {
  const { api, base, ready } = useCommunity()
  return useQuery({
    queryKey: [...base, "board", boardId],
    queryFn: ({ signal }) => api.fetchBoard(boardId, { signal }),
    enabled: ready,
  })
}

export function usePosts(boardId, page) {
  const { api, base, ready } = useCommunity()
  return useQuery({
    queryKey: [...base, "posts", boardId, page],
    queryFn: ({ signal }) => api.fetchPosts(boardId, page, POST_PAGE_SIZE, { signal }),
    enabled: ready,
  })
}

export function useCreatePost(boardId) {
  const { api, base, ready } = useCommunity()
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: values => {
      requireReady(ready)
      return api.createPost(boardId, values)
    },
    onSuccess: () => queryClient.invalidateQueries({ queryKey: [...base, "posts", boardId] }),
  })
}

export function usePost(postId) {
  const { api, base, ready } = useCommunity()
  return useQuery({
    queryKey: [...base, "post", postId],
    queryFn: ({ signal }) => api.fetchPost(postId, { signal }),
    enabled: ready,
  })
}

export function useUpdatePost(postId) {
  const { api, base, ready } = useCommunity()
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: values => {
      requireReady(ready)
      return api.updatePost(postId, values)
    },
    onSuccess: post => {
      queryClient.setQueryData([...base, "post", postId], post)
      queryClient.invalidateQueries({ queryKey: [...base, "posts", post.boardId] })
    },
  })
}

export function useDeletePost(postId) {
  const { api, base, ready } = useCommunity()
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: ({ version }) => {
      requireReady(ready)
      return api.deletePost(postId, version)
    },
    onSuccess: (_, { boardId }) =>
      queryClient.invalidateQueries({ queryKey: [...base, "posts", boardId] }),
  })
}

export function useComments(postId) {
  const { api, base, ready } = useCommunity()
  return useQuery({
    queryKey: [...base, "comments", postId],
    queryFn: ({ signal }) => api.fetchComments(postId, { signal }),
    enabled: ready,
  })
}

export function useCreateComment(postId) {
  const { api, base, ready } = useCommunity()
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: content => {
      requireReady(ready)
      return api.createComment(postId, content)
    },
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: [...base, "comments", postId] })
      queryClient.invalidateQueries({ queryKey: [...base, "posts"] })
    },
  })
}

export function useUpdateComment(postId) {
  const { api, base, ready } = useCommunity()
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: ({ commentId, content, version }) => {
      requireReady(ready)
      return api.updateComment(commentId, content, version)
    },
    onSettled: () => queryClient.invalidateQueries({ queryKey: [...base, "comments", postId] }),
  })
}

export function useDeleteComment(postId) {
  const { api, base, ready } = useCommunity()
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: ({ commentId, version }) => {
      requireReady(ready)
      return api.deleteComment(commentId, version)
    },
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: [...base, "comments", postId] })
      queryClient.invalidateQueries({ queryKey: [...base, "posts"] })
    },
  })
}

// 翻訳は保存しないので Query ではなく Mutation で呼ぶ
// 要求ごとに会社と要求 ID を付け、最後に送った要求の結果だけを表示する
// 会社を切り替えたら、それまでの要求はすべて表示しない（A社 → B社 → A社 と戻った場合も同じ）
// 翻訳の回数は利用者ごとに制限されているため、同じ画面からは同時に1件しか送らない（連続クリック対策）。
// 送った要求は取り消せないので、応答が届くまで（会社を切り替えても）次の要求を送らない
function useTenantScopedTranslation(translate) {
  const { api, base, ready } = useCommunity()
  const [latest, setLatest] = useState(null)
  const [shownContext, setShownContext] = useState(base)
  const [gate] = useState(createTranslationGate)
  const mutation = useMutation({
    mutationFn: ({ targetLanguage }) => {
      requireReady(ready)
      return translate(api, targetLanguage)
    },
    // 自動で再試行しない（429 などで翻訳の回数を使い切らないため）
    retry: false,
    // 表示をリセットしても必ず呼ばれるよう、mutate ごとではなくここで解除する
    onSettled: () => gate.leave(),
  })

  // 会社が変わったら、前の会社で送った要求を忘れる（前回の描画の値と比べる React の書き方）
  if (!isSameContext(shownContext, base)) {
    setShownContext(base)
    setLatest(null)
  }

  // mutate と mutateAsync のどちらから呼んでも、同じ形の要求にする
  // 要求 ID は要求ごとに新しく作るオブジェクト。同じものは二度と作られない
  function request(targetLanguage) {
    const requestId = {}
    setLatest({ context: base, requestId })
    return { targetLanguage, context: base, requestId }
  }

  // 前の要求の応答を待っている間は送らない。mutateAsync は送らなかったことをエラーで返す
  return {
    ...mutation,
    ...resultInContext(mutation, latest, base),
    // 今の会社（Query キーの先頭）。画面側で翻訳結果をこの会社の分として扱うために使う
    context: base,
    // 会社に関係なく、送った翻訳の応答を待っているか。待っている間は翻訳ボタンを押せないようにする
    busy: mutation.isPending,
    mutate: (targetLanguage, options) => {
      if (!gate.enter()) return
      mutation.mutate(request(targetLanguage), options)
    },
    mutateAsync: (targetLanguage, options) => {
      if (!gate.enter()) return Promise.reject(new ApiError("busy"))
      return mutation.mutateAsync(request(targetLanguage), options)
    },
    reset: () => {
      setLatest(null)
      mutation.reset()
    },
  }
}

export function useTranslatePost(postId) {
  return useTenantScopedTranslation((api, targetLanguage) =>
    api.translatePost(postId, targetLanguage),
  )
}

export function useTranslateComment(commentId) {
  return useTenantScopedTranslation((api, targetLanguage) =>
    api.translateComment(commentId, targetLanguage),
  )
}