import { ApiError } from "../../../api/errors.js"

// 実 API（#128）を呼ぶ関数。api には protectedApi と同じ形のオブジェクトを渡す
// パスは protectedApi の決まりに合わせ、先頭に /api を付けない

// ID は正の整数だけを通す。不正な値はリクエストを送る前に止める
function id(value) {
  const text = String(value)
  if (!/^[1-9][0-9]*$/.test(text)) throw new ApiError("validation")
  return text
}

export function createCommunityApi(api) {
  return {
    fetchBoards: ({ signal } = {}) => api.get("/boards", { signal, replay: true }),
    fetchBoard: (boardId, { signal } = {}) =>
      api.get(`/boards/${id(boardId)}`, { signal, replay: true }),
    fetchPosts: (boardId, page, size, { signal } = {}) =>
      api.get(`/boards/${id(boardId)}/posts`, { params: { page, size }, signal, replay: true }),
    createPost: (boardId, { title, content }) =>
      api.post(`/boards/${id(boardId)}/posts`, { title, content }),
    fetchPost: (postId, { signal } = {}) => api.get(`/posts/${id(postId)}`, { signal, replay: true }),
    updatePost: (postId, { title, content, version }) =>
      api.patch(`/posts/${id(postId)}`, { title, content, version }),
    // 削除は protectedApi.delete の params 対応（チームリーダー対応中）のあとに動く
    deletePost: (postId, version) => api.delete(`/posts/${id(postId)}`, { params: { version } }),
    fetchComments: (postId, { signal } = {}) =>
      api.get(`/posts/${id(postId)}/comments`, {
        params: { page: 0, size: 100 },
        signal,
        replay: true,
      }),
    createComment: (postId, content) => api.post(`/posts/${id(postId)}/comments`, { content }),
    updateComment: (commentId, content, version) =>
      api.patch(`/comments/${id(commentId)}`, { content, version }),
    deleteComment: (commentId, version) =>
      api.delete(`/comments/${id(commentId)}`, { params: { version } }),
    translatePost: (postId, targetLanguage) =>
      api.post(`/posts/${id(postId)}/translations`, { targetLanguage }),
    translateComment: (commentId, targetLanguage) =>
      api.post(`/comments/${id(commentId)}/translations`, { targetLanguage }),
  }
}