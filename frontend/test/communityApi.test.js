import assert from "node:assert/strict"
import { test } from "node:test"
import { ApiError } from "../src/api/errors.js"
import { createCommunityApi } from "../src/features/community/api/communityApiClient.js"
import { currentTranslation } from "../src/features/community/lib/translationResult.js"

// protectedApi の代わりに、呼ばれた内容を記録する偽物を使う
function recorder(reply = () => Promise.resolve({ ok: true })) {
  const calls = []
  const api = {}
  for (const method of ["get", "post", "patch", "delete"]) {
    api[method] = (...args) => {
      calls.push([method, ...args])
      return reply()
    }
  }
  return { api, calls }
}

test("reads boards, posts and comments with replay", async () => {
  const { api, calls } = recorder()
  const community = createCommunityApi(api)

  await community.fetchBoards()
  await community.fetchBoard("1")
  await community.fetchPosts("1", 2, 10)
  await community.fetchPost("7")
  await community.fetchComments("7")

  assert.deepEqual(calls, [
    ["get", "/boards", { signal: undefined, replay: true }],
    ["get", "/boards/1", { signal: undefined, replay: true }],
    ["get", "/boards/1/posts", { params: { page: 2, size: 10 }, signal: undefined, replay: true }],
    ["get", "/posts/7", { signal: undefined, replay: true }],
    ["get", "/posts/7/comments", { params: { page: 0, size: 100 }, signal: undefined, replay: true }],
  ])
})

test("sends only the fields the API accepts", async () => {
  const { api, calls } = recorder()
  const community = createCommunityApi(api)

  await community.createPost("1", { title: "題名", content: "本文", extra: "x" })
  await community.updatePost("7", { title: "題名", content: "本文", version: 2, extra: "x" })
  await community.createComment("7", "了解です")
  await community.updateComment("9", "了解しました", 1)

  assert.deepEqual(calls, [
    ["post", "/boards/1/posts", { title: "題名", content: "本文" }],
    ["patch", "/posts/7", { title: "題名", content: "本文", version: 2 }],
    ["post", "/posts/7/comments", { content: "了解です" }],
    ["patch", "/comments/9", { content: "了解しました", version: 1 }],
  ])
})

test("sends translation requests with the target language", async () => {
  const { api, calls } = recorder()
  const community = createCommunityApi(api)

  await community.translatePost("7", "ko")
  await community.translateComment("9", "en")

  assert.deepEqual(calls, [
    ["post", "/posts/7/translations", { targetLanguage: "ko" }],
    ["post", "/comments/9/translations", { targetLanguage: "en" }],
  ])
})

test("sends the version as a query parameter when deleting", async () => {
  const { api, calls } = recorder()
  const community = createCommunityApi(api)

  await community.deletePost("7", 3)
  await community.deleteComment("9", 1)

  assert.deepEqual(calls, [
    ["delete", "/posts/7", { params: { version: 3 } }],
    ["delete", "/comments/9", { params: { version: 1 } }],
  ])
})

test("rejects an invalid id before sending", () => {
  const { api, calls } = recorder()
  const community = createCommunityApi(api)

  for (const bad of ["../1", "0", "-1", "1a", ""]) {
    assert.throws(() => community.fetchPost(bad), error => error instanceof ApiError && error.kind === "validation")
  }
  assert.equal(calls.length, 0)
})

test("passes API errors through without falling back to mock data", async () => {
  for (const [kind, status] of [["authentication", 401], ["forbidden", 403], ["http", 404], ["http", 409]]) {
    const failure = new ApiError(kind, { status })
    const { api } = recorder(() => Promise.reject(failure))
    const community = createCommunityApi(api)

    await assert.rejects(community.fetchBoards(), error => error === failure)
  }
})

test("shows a translation only for the current target, version and language", () => {
  const post = { postId: "7", sourceVersion: 2, targetLanguage: "ko", translatedContent: "번역" }
  const view = { idField: "postId", id: "7", sourceVersion: 2, targetLanguage: "ko" }

  assert.equal(currentTranslation(post, view), post)
  assert.equal(currentTranslation(undefined, view), null)
  assert.equal(currentTranslation(post, { ...view, id: "8" }), null)
  assert.equal(currentTranslation(post, { ...view, sourceVersion: 3 }), null)
  assert.equal(currentTranslation(post, { ...view, targetLanguage: "en" }), null)

  const comment = { commentId: "9", sourceVersion: 0, targetLanguage: "en" }
  assert.equal(
    currentTranslation(comment, { idField: "commentId", id: "9", sourceVersion: 0, targetLanguage: "en" }),
    comment,
  )
  assert.equal(
    currentTranslation(comment, { idField: "postId", id: "9", sourceVersion: 0, targetLanguage: "en" }),
    null,
  )
})