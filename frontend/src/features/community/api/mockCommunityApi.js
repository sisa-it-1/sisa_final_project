import {
  createMockComment,
  createMockPost,
  deleteMockComment,
  deleteMockPost,
  fetchMockBoard,
  fetchMockBoards,
  fetchMockComments,
  fetchMockPost,
  fetchMockPosts,
  translateMockComment,
  translateMockPost,
  updateMockComment,
  updateMockPost,
} from "../mocks/communityMock"

// 仮データ（communityMock.js）を実 API と同じ形の関数にする。開発サーバーでの画面確認だけに使う
export function createMockCommunityApi({ mode, user }) {
  const userId = String(user?.userId)
  const author = { id: userId, displayName: user?.displayName }
  return {
    fetchBoards: () => fetchMockBoards(mode),
    fetchBoard: boardId => fetchMockBoard(boardId, mode),
    fetchPosts: (boardId, page, size) => fetchMockPosts(boardId, page, size, mode),
    createPost: (boardId, values) => createMockPost(boardId, values, author, mode),
    fetchPost: postId => fetchMockPost(postId, mode),
    updatePost: (postId, values) => updateMockPost(postId, values, userId, mode),
    deletePost: (postId, version) => deleteMockPost(postId, version, userId, mode),
    fetchComments: postId => fetchMockComments(postId, mode),
    createComment: (postId, content) => createMockComment(postId, content, author, mode),
    updateComment: (commentId, content, version) =>
      updateMockComment(commentId, content, version, userId, mode),
    deleteComment: (commentId, version) => deleteMockComment(commentId, version, userId, mode),
    translatePost: (postId, targetLanguage) => translateMockPost(postId, targetLanguage, mode),
    translateComment: (commentId, targetLanguage) =>
      translateMockComment(commentId, targetLanguage, mode),
  }
}