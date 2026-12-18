// ※ 仮データ（MOCK）です。実際の API ではありません。
// 形はバックエンドの BoardResponse（#107）に合わせている。
// Controller ができたら api/communityApi.js に置き換える。
import { ApiError } from "@/api/errors"

const boards = [
  { id: "1", scope: "TENANT", branchId: null, name: "全社掲示板" },
  { id: "2", scope: "BRANCH", branchId: "7", name: "新宿店" },
  { id: "3", scope: "BRANCH", branchId: "8", name: "渋谷店" },
]

// 画面の状態を確かめるため、URL に ?mock=empty または ?mock=error を付けると切り替わる
function wait(mode) {
  return new Promise((resolve, reject) => {
    setTimeout(() => {
      if (mode === "error") reject(new ApiError("network"))
      else resolve()
    }, 300)
  })
}

export async function fetchMockBoards(mode) {
  await wait(mode)
  return mode === "empty" ? [] : boards
}


// 投稿一覧の仮データ。形は PostSummaryResponse と PageResponse（#107）に合わせている
const posts = Array.from({ length: 23 }, (_, index) => {
  const id = 23 - index
  return {
    id: String(id),
    boardId: "1",
    title: `お知らせ ${id}：来週のシフトについて`,
    author: id % 2 === 0
      ? { id: "2", displayName: "田中" }
      : { id: "3", displayName: "김민수" },
    commentCount: id % 4,
    content: `お知らせ ${id} の本文です。\n来週のシフト表を確認してください。`,
    version: 0,
    createdAt: new Date(Date.UTC(2026, 11, 1, 0, 0) + id * 60 * 60 * 1000).toISOString(),
    updatedAt: new Date(Date.UTC(2026, 11, 1, 0, 0) + id * 60 * 60 * 1000).toISOString(),
  }
})

export async function fetchMockBoard(boardId, mode) {
  await wait(mode)
  const board = boards.find(item => item.id === boardId)
  if (!board) throw new ApiError("http", { status: 404, code: "COM_NOT_FOUND" })
  return board
}

export async function fetchMockPosts(boardId, page, size, mode) {
  await wait(mode)
  const all = mode === "empty" ? [] : posts.filter(post => post.boardId === boardId)
  const start = page * size
  return {
    items: all.slice(start, start + size),
    page,
    size,
    totalElements: all.length,
    totalPages: Math.ceil(all.length / size),
  }
}

// 投稿の作成（仮）。形は PostResponse（#107）に合わせている
let nextPostId = posts.length + 1

export async function createMockPost(boardId, values, author, mode) {
  await wait(mode)
  if (!boards.some(board => board.id === boardId)) {
    throw new ApiError("http", { status: 404, code: "COM_NOT_FOUND" })
  }
  const now = new Date().toISOString()
  const post = {
    id: String(nextPostId++),
    boardId,
    title: values.title,
    content: values.content,
    author,
    commentCount: 0,
    version: 0,
    createdAt: now,
    updatedAt: now,
  }
  posts.unshift(post)
  return post
}

export async function fetchMockPost(postId, mode) {
  await wait(mode)
  const post = posts.find(item => item.id === postId)
  if (!post) throw new ApiError("http", { status: 404, code: "COM_NOT_FOUND" })
  return post
}

// 投稿の修正（仮）。古い version なら 409、他人の投稿なら 403（バックエンドの PostService と同じ）
export async function updateMockPost(postId, values, userId, mode) {
  await wait(mode)
  const post = posts.find(item => item.id === postId)
  if (!post) throw new ApiError("http", { status: 404, code: "COM_NOT_FOUND" })
  if (post.author.id !== userId) throw new ApiError("http", { status: 403, code: "COM_FORBIDDEN" })
  // 確認用：タイトルに「[409]」を入れると、他の人が先に修正した場合と同じ 409 を返す
  if (values.title.includes("[409]") || post.version !== values.version) {
    throw new ApiError("http", { status: 409, code: "COM_STATE_CONFLICT" })
  }
  post.title = values.title
  post.content = values.content
  post.version += 1
  post.updatedAt = new Date().toISOString()
  return post
}

// 投稿の削除（仮）。バックエンドと同じく、他人の投稿は 403、古い version は 409
export async function deleteMockPost(postId, version, userId, mode) {
  await wait(mode)
  const index = posts.findIndex(item => item.id === postId)
  if (index < 0) throw new ApiError("http", { status: 404, code: "COM_NOT_FOUND" })
  const post = posts[index]
  if (post.author.id !== userId) throw new ApiError("http", { status: 403, code: "COM_FORBIDDEN" })
  if (post.version !== version) throw new ApiError("http", { status: 409, code: "COM_STATE_CONFLICT" })
  posts.splice(index, 1)
}

// コメントの仮データ。形は CommentResponse（#107）に合わせている。古い順（バックエンドの C06 と同じ）
let nextCommentId = 1
const comments = []
for (const post of posts) {
  for (let i = 0; i < post.commentCount; i++) {
    const time = new Date(new Date(post.createdAt).getTime() + (i + 1) * 10 * 60 * 1000).toISOString()
    comments.push({
      id: String(nextCommentId++),
      postId: post.id,
      content: `コメント ${i + 1} です。`,
      author: i % 2 === 0 ? { id: "2", displayName: "田中" } : { id: "3", displayName: "김민수" },
      version: 0,
      createdAt: time,
      updatedAt: time,
    })
  }
}

function findPost(postId) {
  const post = posts.find(item => item.id === postId)
  if (!post) throw new ApiError("http", { status: 404, code: "COM_NOT_FOUND" })
  return post
}

export async function fetchMockComments(postId, mode) {
  await wait(mode)
  findPost(postId)
  const items = comments.filter(comment => comment.postId === postId)
  return { items, page: 0, size: 100, totalElements: items.length, totalPages: 1 }
}

export async function createMockComment(postId, content, author, mode) {
  await wait(mode)
  const post = findPost(postId)
  const now = new Date().toISOString()
  const comment = {
    id: String(nextCommentId++),
    postId,
    content,
    author,
    version: 0,
    createdAt: now,
    updatedAt: now,
  }
  comments.push(comment)
  post.commentCount += 1
  return comment
}

function findComment(commentId, userId, version) {
  const comment = comments.find(item => item.id === commentId)
  if (!comment) throw new ApiError("http", { status: 404, code: "COM_NOT_FOUND" })
  if (comment.author.id !== userId) throw new ApiError("http", { status: 403, code: "COM_FORBIDDEN" })
  if (comment.version !== version) throw new ApiError("http", { status: 409, code: "COM_STATE_CONFLICT" })
  return comment
}

// コメントの修正（仮）。確認用：本文に「[409]」を入れると 409 を返す
export async function updateMockComment(commentId, content, version, userId, mode) {
  await wait(mode)
  const comment = findComment(commentId, userId, version)
  if (content.includes("[409]")) throw new ApiError("http", { status: 409, code: "COM_STATE_CONFLICT" })
  comment.content = content
  comment.version += 1
  comment.updatedAt = new Date().toISOString()
  return comment
}

// コメントの削除（仮）
export async function deleteMockComment(commentId, version, userId, mode) {
  await wait(mode)
  const comment = findComment(commentId, userId, version)
  comments.splice(comments.indexOf(comment), 1)
  const post = posts.find(item => item.id === comment.postId)
  if (post) post.commentCount -= 1
}

// 投稿の翻訳（仮）。実際は Azure Translator を呼ぶ（C09）。形は api-design の翻訳応答に合わせている
// 確認用：タイトルに「[503]」があると、翻訳サービス障害と同じ 503 を返す
const languageMark = { ko: "[한국어]", ja: "[日本語]", en: "[English]" }

export async function translateMockPost(postId, targetLanguage, mode) {
  await wait(mode)
  const post = findPost(postId)
  if (!languageMark[targetLanguage]) {
    throw new ApiError("http", { status: 400, code: "TRN_LANGUAGE_UNSUPPORTED" })
  }
  if (post.title.includes("[503]")) {
    throw new ApiError("http", { status: 503, code: "TRN_PROVIDER_UNAVAILABLE" })
  }
  const mark = languageMark[targetLanguage]
  return {
    postId,
    sourceVersion: post.version,
    targetLanguage,
    translatedTitle: `${mark} ${post.title}`,
    translatedContent: `${mark} ${post.content}`,
  }
}

// コメントの翻訳（仮）。形は api-design の TRN-API-02 に合わせている
// 確認用：内容に「[503]」があると、翻訳サービス障害と同じ 503 を返す
export async function translateMockComment(commentId, targetLanguage, mode) {
  await wait(mode)
  const comment = comments.find(item => item.id === commentId)
  if (!comment) throw new ApiError("http", { status: 404, code: "COM_NOT_FOUND" })
    findPost(comment.postId)
  if (!languageMark[targetLanguage]) {
    throw new ApiError("http", { status: 400, code: "TRN_LANGUAGE_UNSUPPORTED" })
  }
  if (comment.content.includes("[503]")) {
    throw new ApiError("http", { status: 503, code: "TRN_PROVIDER_UNAVAILABLE" })
  }
  return {
    commentId,
    sourceVersion: comment.version,
    targetLanguage,
    translatedContent: `${languageMark[targetLanguage]} ${comment.content}`,
  }
}