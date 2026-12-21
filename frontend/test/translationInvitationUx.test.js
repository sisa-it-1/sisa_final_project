import assert from "node:assert/strict"
import { existsSync, readdirSync, readFileSync } from "node:fs"
import { registerHooks } from "node:module"
import { describe, test } from "node:test"
import { MutationObserver, QueryClient, QueryClientProvider } from "@tanstack/react-query"
import { createElement as h } from "react"
import { renderToStaticMarkup } from "react-dom/server"
import { MemoryRouter, Outlet, Route, Routes } from "react-router"
import { I18nextProvider } from "react-i18next"
import { transformWithOxc } from "vite"
import { ApiError } from "../src/api/errors.js"
import { communityContext } from "../src/features/community/lib/communityContext.js"
import {
  TRANSLATION_LANGUAGES,
  canRetryTranslation,
  createTranslationGate,
  hasNewerSource,
  initialTranslationView,
  shownTranslation,
  targetLanguageOf,
  translateAction,
  translationViewReducer,
  uiTranslationLanguage,
} from "../src/features/community/lib/translationView.js"
import {
  copyToClipboard,
  invitationBranchChoice,
  invitationDisplayStatus,
  issuedInvitationFor,
} from "../src/features/organization/lib/invitationView.js"
import {
  activeBranchOptions,
  invitationListOptions,
} from "../src/features/organization/api/organizationQueries.js"
import { myTenantsQueryOptions } from "../src/features/organization/api/myTenantsQuery.js"
import { statusBadgeModel } from "../src/lib/workStatus.js"

// ブラウザの保存領域に何も書かないことを確かめるため、書き込みを記録する
const storageWrites = []
const fakeStorage = { getItem: () => null, setItem: (...args) => storageWrites.push(args), removeItem: () => {} }
// sonner は読み込み時に <style> を head に追加するため、その分だけの最小限の document を用意する
const element = () => ({ appendChild() {}, setAttribute() {}, styleSheet: null })
globalThis.document = {
  documentElement: {}, head: element(), createElement: element, createTextNode: () => ({}),
  getElementsByTagName: () => [element()],
}
Object.defineProperty(globalThis, "localStorage", { configurable: true, value: fakeStorage })
Object.defineProperty(globalThis, "sessionStorage", { configurable: true, value: fakeStorage })
const { default: i18n, i18nReady } = await import("../src/i18n/index.js")
await i18nReady
storageWrites.length = 0

// assignmentReportUx.test.js と同じ方法で JSX を Node のサーバーレンダラー向けに変換する
const src = new URL("../src/", import.meta.url)
const compiled = new Map(await Promise.all(
  readdirSync(src, { recursive: true }).filter(path => path.endsWith(".jsx")).map(async path => {
    const url = new URL(path, src)
    const { code } = await transformWithOxc(readFileSync(url, "utf8"), path, { jsx: { runtime: "automatic" } })
    return [url.href, code]
  }),
))
const hooks = registerHooks({
  resolve(specifier, context, next) {
    if (context.parentURL?.startsWith(src.href) && /^(?:@\/|\.)/.test(specifier)) {
      const url = specifier.startsWith("@/") ? new URL(specifier.slice(2), src) : new URL(specifier, context.parentURL)
      if (specifier.startsWith("@/") && /\.jsx?$/.test(url.pathname)) return { shortCircuit: true, url: url.href }
      for (const ext of [".jsx", ".js"]) {
        if (existsSync(new URL(url.href + ext))) return { shortCircuit: true, url: url.href + ext }
      }
    }
    return next(specifier, context)
  },
  load(url, context, next) {
    if (compiled.has(url)) return { shortCircuit: true, format: "module", source: compiled.get(url) }
    if (url === new URL("app/providers/authOwner.js", src).href) {
      const source = readFileSync(new URL(url), "utf8").replace("import.meta.env.AUTH_ORIGIN", "null")
      return { shortCircuit: true, format: "module", source }
    }
    return next(url, context)
  },
})
const [{ TranslatableContent }, { default: InvitationForm }, { default: IssuedInvitationLink },
  { default: InvitationManagePage }, { getCommunityErrorKey }] = await Promise.all([
  import("../src/features/community/components/TranslatableContent.jsx"),
  import("../src/features/organization/components/InvitationForm.jsx"),
  import("../src/features/organization/components/IssuedInvitationLink.jsx"),
  import("../src/features/organization/pages/InvitationManagePage.jsx"),
  import("../src/features/community/lib/communityErrors.js"),
])
hooks.deregister()

const read = path => readFileSync(new URL(`../src/${path}`, import.meta.url), "utf8")
const flatten = (object, prefix = "") => Object.entries(object).flatMap(([key, value]) => {
  const path = prefix + key
  return value && typeof value === "object" ? flatten(value, path + ".") : [[path, value]]
})

async function inLanguage(language, run) {
  const previous = i18n.language
  await i18n.changeLanguage(language)
  try {
    return await run()
  } finally {
    await i18n.changeLanguage(previous)
  }
}

const tenantA = communityContext({ user: { userId: 3 }, scope: "TENANT", tenantId: 7 }).base
const tenantB = communityContext({ user: { userId: 3 }, scope: "TENANT", tenantId: 8 }).base
const otherUser = communityContext({ user: { userId: 4 }, scope: "TENANT", tenantId: 7 }).base
const postTarget = { idField: "postId", id: "11", sourceVersion: 2 }
const commentTarget = { idField: "commentId", id: "21", sourceVersion: 0 }
const postResult = (language, extra = {}) => ({
  postId: "11", sourceVersion: 2, targetLanguage: language,
  translatedTitle: `title-${language}`, translatedContent: `content-${language}`, ...extra,
})
const commentResult = (language, extra = {}) => ({
  commentId: "21", sourceVersion: 0, targetLanguage: language, translatedContent: `comment-${language}`, ...extra,
})
const succeeded = (state, { context = tenantA, target = postTarget, language, result }) =>
  translationViewReducer(state, { type: "succeeded", context, target, language, result })

describe("翻訳先の言語", () => {
  test("画面の言語を翻訳先の初期値にする（地域付きのコードも受け付ける）", () => {
    for (const [ui, expected] of [["ja", "ja"], ["ko", "ko"], ["ko-KR", "ko"], ["ja-JP", "ja"], ["KO_kr", "ko"],
      ["en", "ja"], ["", "ja"], [undefined, "ja"], [null, "ja"]]) {
      assert.equal(uiTranslationLanguage(ui), expected, String(ui))
    }
    const state = initialTranslationView(tenantA)
    assert.equal(targetLanguageOf(state, "ja"), "ja")
    assert.equal(targetLanguageOf(state, "ko"), "ko")
  })

  test("自分で選んだ言語は画面の言語を変えても上書きしない", () => {
    const state = translationViewReducer(initialTranslationView(tenantA), { type: "select", language: "en" })
    assert.equal(targetLanguageOf(state, "ja"), "en")
    assert.equal(targetLanguageOf(state, "ko"), "en")
  })

  test("バックエンドが対応しない言語は選べない", () => {
    assert.deepEqual(TRANSLATION_LANGUAGES, ["ko", "ja", "en"])
    const state = initialTranslationView(tenantA)
    for (const language of ["zh", "", null, "KO", "toString"]) {
      assert.equal(translationViewReducer(state, { type: "select", language }), state, String(language))
    }
  })

  test("画面の言語を変えても翻訳の要求は出さない（ボタンの動きが変わるだけ）", () => {
    let state = succeeded(initialTranslationView(tenantA), { language: "ja", result: postResult("ja") })
    assert.equal(translateAction(state, targetLanguageOf(state, "ja")), null)
    // 画面を韓国語にしても、表示中の日本語の翻訳はそのまま。韓国語は利用者が押したときだけ翻訳する
    assert.equal(shownTranslation(state).targetLanguage, "ja")
    assert.equal(translateAction(state, targetLanguageOf(state, "ko")), "translate")
    state = translationViewReducer(state, { type: "showOriginal" })
    assert.equal(translateAction(state, targetLanguageOf(state, "ja")), "showTranslation")
  })
})

describe("原文と翻訳文の切り替え", () => {
  test("翻訳に成功すると翻訳文を表示し、原文の表示に戻せる", () => {
    let state = initialTranslationView(tenantA)
    assert.equal(shownTranslation(state), null)
    assert.equal(translateAction(state, "ko"), "translate")
    const result = postResult("ko")
    state = succeeded(state, { language: "ko", result })
    assert.equal(shownTranslation(state), result)
    assert.equal(translateAction(state, "ko"), null)
    state = translationViewReducer(state, { type: "showOriginal" })
    assert.equal(shownTranslation(state), null)
    // 翻訳文をもう一度表示するときは API を呼ばず、同じ結果を使う
    assert.equal(translateAction(state, "ko"), "showTranslation")
    state = translationViewReducer(state, { type: "showTranslation", language: "ko" })
    assert.equal(shownTranslation(state), result)
  })

  test("原文 ↔ 翻訳文を繰り返しても同じ結果を使い続ける", () => {
    let state = succeeded(initialTranslationView(tenantA), { language: "ko", result: postResult("ko") })
    const first = shownTranslation(state)
    for (let i = 0; i < 5; i++) {
      state = translationViewReducer(state, { type: "showOriginal" })
      assert.equal(translateAction(state, "ko"), "showTranslation")
      state = translationViewReducer(state, { type: "showTranslation", language: "ko" })
      assert.equal(shownTranslation(state), first)
    }
  })

  test("翻訳していない言語は表示を切り替えない", () => {
    const state = initialTranslationView(tenantA)
    assert.equal(translationViewReducer(state, { type: "showTranslation", language: "ko" }), state)
  })

  test("言語ごとに別の翻訳として持ち、別の言語の結果を同じものとして扱わない", () => {
    let state = succeeded(initialTranslationView(tenantA), { language: "ko", result: postResult("ko") })
    assert.equal(translateAction(state, "en"), "translate")
    // 英語を要求したのに韓国語の応答が届いた場合は受け取らない
    assert.equal(succeeded(state, { language: "en", result: postResult("ko") }), state)
    state = succeeded(state, { language: "en", result: postResult("en") })
    assert.equal(shownTranslation(state).translatedContent, "content-en")
    state = translationViewReducer(state, { type: "showTranslation", language: "ko" })
    assert.equal(shownTranslation(state).translatedContent, "content-ko")
  })

  test("投稿とコメントの翻訳を取り違えない", () => {
    const state = initialTranslationView(tenantA)
    // 投稿の画面にコメントの応答、コメントの画面に投稿の応答が届いても受け取らない
    assert.equal(succeeded(state, { target: postTarget, language: "ko", result: commentResult("ko", { commentId: "11" }) }), state)
    assert.equal(succeeded(state, { target: commentTarget, language: "ko", result: postResult("ko", { postId: "21" }) }), state)
    const comment = succeeded(state, { target: commentTarget, language: "ko", result: commentResult("ko") })
    assert.equal(shownTranslation(comment).translatedContent, "comment-ko")
  })

  test("原文が更新されたら前の version の翻訳は受け取らず、新しい version の翻訳は案内に回す", () => {
    const state = initialTranslationView(tenantA)
    const stale = postResult("ko", { sourceVersion: 1 })
    const newer = postResult("ko", { sourceVersion: 3 })
    assert.equal(succeeded(state, { language: "ko", result: stale }), state)
    assert.equal(succeeded(state, { language: "ko", result: newer }), state)
    assert.equal(hasNewerSource(newer, postTarget), true)
    assert.equal(hasNewerSource(stale, postTarget), false)
    assert.equal(hasNewerSource(postResult("ko"), postTarget), false)
    assert.equal(hasNewerSource(newer, { ...postTarget, id: "12" }), false)
    assert.equal(hasNewerSource(undefined, postTarget), false)
  })

  test("翻訳文は投稿の原文データを書き換えない", () => {
    const post = { postId: "11", title: "原文", content: "本文\n2行目", version: 2 }
    const snapshot = structuredClone(post)
    const state = succeeded(initialTranslationView(tenantA), { language: "ko", result: postResult("ko") })
    assert.ok(shownTranslation(state))
    assert.deepEqual(post, snapshot)
  })
})

describe("会社・利用者の切り替え", () => {
  test("会社を切り替えると前の会社の翻訳と選択を忘れる", () => {
    let state = translationViewReducer(initialTranslationView(tenantA), { type: "select", language: "en" })
    state = succeeded(state, { language: "en", result: postResult("en") })
    const switched = translationViewReducer(state, { type: "context", context: tenantB })
    assert.deepEqual(switched, initialTranslationView(tenantB))
    assert.equal(translateAction(switched, "en"), "translate")
    // 同じ会社なら何もしない
    assert.equal(translationViewReducer(state, { type: "context", context: [...tenantA] }), state)
  })

  test("利用者が変わった場合も前の翻訳を忘れる", () => {
    const state = succeeded(initialTranslationView(tenantA), { language: "ko", result: postResult("ko") })
    assert.deepEqual(translationViewReducer(state, { type: "context", context: otherUser }), initialTranslationView(otherUser))
  })

  test("切り替え後に届いた前の会社の翻訳は受け取らない", () => {
    const state = initialTranslationView(tenantB)
    assert.equal(succeeded(state, { context: tenantA, language: "ko", result: postResult("ko") }), state)
    assert.equal(succeeded(state, { context: otherUser, language: "ko", result: postResult("ko") }), state)
  })
})

describe("翻訳の重複要求の防止", () => {
  function deferred() {
    let resolve
    let reject
    const promise = new Promise((ok, ng) => {
      resolve = ok
      reject = ng
    })
    return { promise, resolve, reject }
  }

  // useTenantScopedTranslation と同じ組み立て（門 + retry: false + onSettled で解除）で、実際の Mutation を動かす
  function translator(reply) {
    const client = new QueryClient()
    const gate = createTranslationGate()
    const calls = []
    const observer = new MutationObserver(client, {
      mutationFn: language => {
        calls.push(language)
        return reply(language)
      },
      retry: false,
      onSettled: () => gate.leave(),
    })
    const click = language => {
      if (!gate.enter()) return null
      return observer.mutate(language).catch(() => {})
    }
    return { calls, click, gate, observer }
  }

  test("翻訳中の連続クリックは1件だけ送り、応答後はもう一度送れる", async () => {
    const pending = deferred()
    const { calls, click, gate } = translator(() => pending.promise)
    const first = click("ko")
    assert.ok(first)
    for (let i = 0; i < 5; i++) assert.equal(click("ko"), null)
    // 翻訳中に別の言語を選んでも送らない（前の要求は取り消せないため）
    assert.equal(click("en"), null)
    await new Promise(resolve => setTimeout(resolve, 0))
    assert.deepEqual(calls, ["ko"])
    assert.equal(gate.busy, true)
    pending.resolve(postResult("ko"))
    await first
    assert.equal(gate.busy, false)
    await click("en")
    assert.deepEqual(calls, ["ko", "en"])
  })

  test("失敗（429 など）は自動で再試行せず、利用者の操作でだけ再試行できる", async () => {
    let count = 0
    const { calls, click, observer } = translator(() => {
      count++
      return Promise.reject(new ApiError("rateLimit", { status: 429, code: "TRN_RATE_LIMITED" }))
    })
    await click("ko")
    await new Promise(resolve => setTimeout(resolve, 20))
    assert.equal(count, 1)
    assert.equal(observer.getCurrentResult().isError, true)
    assert.equal(canRetryTranslation(observer.getCurrentResult().error), true)
    await click("ko")
    assert.deepEqual(calls, ["ko", "ko"])
  })

  test("門は応答が届くまで閉じたまま、届いたら開く", () => {
    const gate = createTranslationGate()
    assert.equal(gate.enter(), true)
    assert.equal(gate.enter(), false)
    gate.leave()
    assert.equal(gate.enter(), true)
  })

  test("翻訳の hook は門と retry: false を使い、mutate ごとの解除に頼らない", () => {
    const source = read("features/community/hooks/useCommunityQueries.js")
    const hook = source.slice(source.indexOf("function useTenantScopedTranslation"))
    assert.match(hook, /useState\(createTranslationGate\)/)
    assert.match(hook, /retry: false/)
    assert.match(hook, /onSettled: \(\) => gate\.leave\(\)/)
    assert.match(hook, /mutate: \(targetLanguage, options\) => \{\n\s+if \(!gate\.enter\(\)\) return/)
  })
})

describe("翻訳のエラー", () => {
  test("エラーごとの文言（内部の情報は出さない）", () => {
    assert.equal(getCommunityErrorKey(new ApiError("rateLimit", { status: 429, code: "TRN_RATE_LIMITED" })),
      "community.errors.translationLimited")
    assert.equal(getCommunityErrorKey(new ApiError("http", { status: 503, code: "TRN_PROVIDER_UNAVAILABLE" })),
      "community.errors.translationUnavailable")
    assert.equal(getCommunityErrorKey(new ApiError("http", { status: 503, code: "TRN_RATE_LIMIT_UNAVAILABLE" })),
      "community.errors.translationUnavailable")
    assert.equal(getCommunityErrorKey(new ApiError("network")), "errors.network")
    assert.equal(getCommunityErrorKey(new ApiError("http", { status: 404, code: "COM_NOT_FOUND" })), "community.errors.notFound")
  })

  test("再試行できるのは、時間をおけば成功しうるエラーだけ", () => {
    for (const error of [
      new ApiError("network"),
      new ApiError("timeout"),
      new ApiError("rateLimit", { status: 429, code: "TRN_RATE_LIMITED" }),
      new ApiError("http", { status: 503, code: "TRN_PROVIDER_UNAVAILABLE" }),
      new ApiError("http", { status: 503, code: "TRN_RATE_LIMIT_UNAVAILABLE" }),
      new ApiError("http", { status: 500 }),
      new ApiError("unknown"),
    ]) assert.equal(canRetryTranslation(error), true, `${error.kind}:${error.code}`)
    for (const error of [
      null,
      new ApiError("authentication", { status: 401 }),
      new ApiError("forbidden", { status: 403, code: "COM_FORBIDDEN" }),
      new ApiError("http", { status: 404, code: "COM_NOT_FOUND" }),
      new ApiError("http", { status: 404 }),
      new ApiError("http", { status: 400, code: "TRN_LANGUAGE_UNSUPPORTED" }),
      new ApiError("validation", { status: 400, code: "COMMON_VALIDATION_FAILED" }),
      new ApiError("cancelled"),
    ]) assert.equal(canRetryTranslation(error), false, `${error?.kind}:${error?.code}`)
  })

  test("失敗した翻訳は成功した結果として残さない", () => {
    const state = initialTranslationView(tenantA)
    assert.equal(succeeded(state, { language: "ko", result: undefined }), state)
    assert.equal(succeeded(state, { language: "ko", result: null }), state)
  })
})

// 翻訳の操作の描画。translate は useTranslatePost / useTranslateComment の戻り値と同じ形の偽物
function fakeTranslate(overrides = {}) {
  return {
    context: tenantA, data: undefined, variables: undefined, error: null,
    isError: false, isPending: false, busy: false, mutate: () => {}, reset: () => {}, ...overrides,
  }
}

function renderTranslation(language, props) {
  return inLanguage(language, () => renderToStaticMarkup(h(I18nextProvider, { i18n }, h(TranslatableContent, {
    target: postTarget,
    original: h("p", { "data-original": "" }, "原文の本文"),
    renderTranslation: result => h("p", { "data-translated": "" }, result.translatedContent),
    ...props,
  }))))
}

describe("翻訳の操作の表示", () => {
  test("最初は原文と、画面の言語を選んだ翻訳ボタンを表示する", async () => {
    const ja = await renderTranslation("ja", { translate: fakeTranslate() })
    assert.match(ja, /data-original/)
    assert.doesNotMatch(ja, /data-translated/)
    assert.match(ja, /<option value="ja" selected="">日本語<\/option>/)
    assert.match(ja, />翻訳<\/button>/)
    const ko = await renderTranslation("ko", { translate: fakeTranslate() })
    assert.match(ko, /<option value="ko" selected="">한국어<\/option>/)
    assert.match(ko, />번역<\/button>/)
  })

  test("翻訳中はボタンと言語の選択を押せず、翻訳中と表示する", async () => {
    const html = await renderTranslation("ja", {
      translate: fakeTranslate({ isPending: true, busy: true, variables: { targetLanguage: "ja" } }),
    })
    assert.match(html, /<button[^>]*disabled=""[^>]*aria-busy="true"[^>]*>.*翻訳中…<\/button>/)
    assert.match(html, /<select[^>]*disabled=""/)
    assert.match(html, /翻訳しています。しばらくお待ちください。/)
    assert.match(html, /data-original/)
  })

  test("翻訳が届くと原文の場所に翻訳文を表示し、言語付きの機械翻訳の表示と原文に戻るボタンを出す", async () => {
    const translate = fakeTranslate({ data: postResult("ko"), variables: { targetLanguage: "ko" } })
    const html = await renderTranslation("ko", { translate })
    assert.match(html, /data-translated/)
    assert.doesNotMatch(html, /data-original/)
    assert.match(html, /lang="ko"/)
    assert.match(html, /기계 번역\(한국어\)/)
    assert.match(html, />원문 보기<\/button>/)
    // 表示中の言語の翻訳ボタンは出さない（同じ翻訳を二度要求しない）
    assert.doesNotMatch(html, />번역<\/button>/)
  })

  test("別の会社の要求で届いた翻訳は表示しない", async () => {
    const html = await renderTranslation("ko", {
      translate: fakeTranslate({ context: tenantB, data: undefined, variables: { targetLanguage: "ko" } }),
    })
    assert.match(html, /data-original/)
    assert.doesNotMatch(html, /data-translated/)
  })

  test("原文の version が違う翻訳は表示せず、原文が更新された案内を出す", async () => {
    const html = await renderTranslation("ja", {
      translate: fakeTranslate({ data: postResult("ja", { sourceVersion: 3 }), variables: { targetLanguage: "ja" } }),
    })
    assert.match(html, /data-original/)
    assert.doesNotMatch(html, /data-translated/)
    assert.match(html, /翻訳中に原文が更新されたため/)
  })

  test("失敗しても原文を表示したまま、回数の上限は再試行ボタンを出す", async () => {
    const error = new ApiError("rateLimit", { status: 429, code: "TRN_RATE_LIMITED" })
    const ja = await renderTranslation("ja", { translate: fakeTranslate({ isError: true, error }) })
    assert.match(ja, /data-original/)
    assert.match(ja, /role="alert"/)
    assert.match(ja, /翻訳できませんでした。原文はそのまま表示しています。 翻訳の回数が上限に達しました。/)
    assert.match(ja, />再試行<\/button>/)
    const ko = await renderTranslation("ko", { translate: fakeTranslate({ isError: true, error }) })
    assert.match(ko, />다시 시도<\/button>/)
  })

  test("権限がない・削除されたときは再試行ボタンを出さない", async () => {
    for (const error of [
      new ApiError("forbidden", { status: 403, code: "COM_FORBIDDEN" }),
      new ApiError("http", { status: 404, code: "COM_NOT_FOUND" }),
    ]) {
      const html = await renderTranslation("ja", { translate: fakeTranslate({ isError: true, error }) })
      assert.match(html, /role="alert"/)
      assert.doesNotMatch(html, /再試行/)
      assert.match(html, /data-original/)
    }
  })

  test("翻訳文・原文は HTML として解釈せず、改行を保つ", async () => {
    const result = postResult("ja", { translatedContent: "<img src=x onerror=alert(1)>\n2行目" })
    const html = await renderTranslation("ja", {
      translate: fakeTranslate({ data: result, variables: { targetLanguage: "ja" } }),
    })
    assert.match(html, /&lt;img src=x onerror=alert\(1\)&gt;\n2行目/)
    assert.doesNotMatch(html, /<img/)
    for (const file of ["features/community/components/TranslatableContent.jsx",
      "features/community/components/PostTranslation.jsx", "features/community/components/CommentTranslation.jsx"]) {
      assert.doesNotMatch(read(file), /dangerouslySetInnerHTML/, file)
    }
    assert.match(read("features/community/components/PostTranslation.jsx"), /whitespace-pre-wrap/)
    assert.match(read("features/community/components/CommentTranslation.jsx"), /whitespace-pre-wrap/)
  })

  test("投稿・コメントは同じ操作の部品を使い、原文の version ごとに作り直す", () => {
    assert.match(read("features/community/components/PostTranslation.jsx"), /<TranslatableContent/)
    assert.match(read("features/community/components/CommentTranslation.jsx"), /<TranslatableContent/)
    assert.match(read("pages/community/PostDetailPage.jsx"), /<PostTranslation key=\{post\.data\.version\}/)
    assert.match(read("features/community/components/CommentItem.jsx"), /<CommentTranslation\s+key=\{comment\.version\}/)
  })

  test("翻訳文をブラウザに保存しない", () => {
    for (const file of ["features/community/components/TranslatableContent.jsx", "features/community/lib/translationView.js",
      "features/community/hooks/useCommunityQueries.js"]) {
      assert.doesNotMatch(read(file), /localStorage|sessionStorage|indexedDB/, file)
    }
  })
})

describe("招待リンクのコピー", () => {
  const url = "https://example.test/invite#token=" + "a".repeat(43)

  test("書き込みに成功したときだけ copied を返し、1回だけ書き込む", async () => {
    const writes = []
    assert.equal(await copyToClipboard(url, { writeText: async text => { writes.push(text) } }), "copied")
    assert.deepEqual(writes, [url])
  })

  test("権限の拒否・書き込みの失敗は failed", async () => {
    const denied = { writeText: () => Promise.reject(Object.assign(new Error("denied"), { name: "NotAllowedError" })) }
    assert.equal(await copyToClipboard(url, denied), "failed")
    assert.equal(await copyToClipboard(url, { writeText: () => { throw new Error("sync") } }), "failed")
  })

  test("Clipboard API がないときは unsupported", async () => {
    assert.equal(await copyToClipboard(url, undefined), "unsupported")
    assert.equal(await copyToClipboard(url, null), "unsupported")
    assert.equal(await copyToClipboard(url, {}), "unsupported")
  })

  test("リンクがなければコピーしない", async () => {
    let called = false
    const clipboard = { writeText: async () => { called = true } }
    assert.equal(await copyToClipboard("", clipboard), "failed")
    assert.equal(await copyToClipboard(undefined, clipboard), "failed")
    assert.equal(called, false)
  })

  test("コピーは招待を発行し直さず、成功の通知にリンクを含めない", () => {
    const page = read("features/organization/pages/InvitationManagePage.jsx")
    const copy = page.slice(page.indexOf("async function handleCopy"), page.indexOf("function handleRequestRevoke"))
    assert.doesNotMatch(copy, /issueInvitation|change\(/)
    assert.match(copy, /await copyToClipboard\(target\.url\)/)
    assert.match(copy, /if \(latestIssued\.current !== target\) return/)
    assert.match(copy, /toast\.success\(t\("organization\.invitations\.issued\.copied"\)\)/)
    assert.match(copy, /toast\.error\(t\("organization\.invitations\.issued\.copyFailed"\)\)/)
    assert.doesNotMatch(copy, /console\./)
    for (const language of ["ja", "ko"]) {
      for (const key of ["copied", "copyFailed"]) {
        assert.doesNotMatch(i18n.getFixedT(language)(`organization.invitations.issued.${key}`), /token|http/)
      }
    }
  })

  test("招待リンク・トークンをブラウザに保存・出力しない", () => {
    for (const file of ["features/organization/pages/InvitationManagePage.jsx",
      "features/organization/components/IssuedInvitationLink.jsx", "features/organization/lib/invitationView.js"]) {
      assert.doesNotMatch(read(file), /localStorage|sessionStorage|indexedDB|console\./, file)
    }
    // 画面の言語の保存（既存）以外は書き込まない
    assert.deepEqual(storageWrites.filter(([key]) => key !== "tsunagu-work.language"), [])
    assert.ok(storageWrites.every(([, value]) => value === "ja" || value === "ko"))
  })
})

describe("発行した招待リンクの表示", () => {
  const issued = {
    userId: "3", tenantId: "7", url: "https://example.test/invite#token=" + "b".repeat(43),
    expiresAt: "2026-12-22T03:00:00Z", email: "staff@example.com",
  }

  test("発行した利用者・会社の画面でだけ表示する", () => {
    assert.equal(issuedInvitationFor(issued, { userId: "3", tenantId: "7" }), issued)
    assert.equal(issuedInvitationFor(issued, { userId: 3, tenantId: 7 }), issued)
    assert.equal(issuedInvitationFor(issued, { userId: "3", tenantId: "8" }), null)
    assert.equal(issuedInvitationFor(issued, { userId: "4", tenantId: "7" }), null)
    assert.equal(issuedInvitationFor(issued, {}), null)
    assert.equal(issuedInvitationFor(null, { userId: "3", tenantId: "7" }), null)
  })

  for (const [language, expected] of [
    ["ja", ["招待リンクを発行しました", "招待先: staff@example.com", "招待リンクをコピー", "有効期限（UTC）",
      "2026/12/22 3:00 UTC", "招待リンクの使い方", "メールは自動送信されません", "閉じる"]],
    ["ko", ["초대 링크를 발급했습니다", "초대 대상: staff@example.com", "초대 링크 복사", "유효기간(UTC)",
      "UTC", "초대 링크 사용 방법", "이메일은 자동으로 발송되지 않습니다", "닫기"]],
  ]) {
    test(`リンク・コピー・有効期限・使い方を表示する（${language}）`, async () => {
      const html = await inLanguage(language, () => renderToStaticMarkup(h(I18nextProvider, { i18n },
        h(IssuedInvitationLink, { issued, onCopy: () => {}, onClose: () => {} }))))
      for (const text of expected) assert.ok(html.includes(text), `${language}: ${text}`)
      assert.match(html, /<input[^>]*readOnly=""[^>]*value="https:\/\/example\.test\/invite#token=b{43}"|<input[^>]*value="https:\/\/example\.test\/invite#token=b{43}"[^>]*readOnly=""/)
      // ラベルと入力欄が結び付いている
      const id = /<input id="([^"]+)"/.exec(html)?.[1]
      assert.ok(id && html.includes(`for="${id}"`))
    })
  }

  test("有効期限が読めない値なら日時不明と表示する", async () => {
    const html = await inLanguage("ja", () => renderToStaticMarkup(h(I18nextProvider, { i18n },
      h(IssuedInvitationLink, { issued: { ...issued, expiresAt: "invalid" }, onCopy: () => {}, onClose: () => {} }))))
    assert.ok(html.includes(i18n.getFixedT("ja")("common.dateUnavailable")))
  })

  test("発行の応答の招待リンクを使い、URL のホストを固定しない", () => {
    const page = read("features/organization/pages/InvitationManagePage.jsx")
    assert.match(page, /new URL\(result\.result\.inviteUrl, window\.location\.origin\)\.href/)
    assert.doesNotMatch(page, /localhost|28080|amazonaws/)
  })
})

describe("招待先の店舗と権限", () => {
  const branch = (id, status = "ACTIVE") => ({ id, name: `店舗${id}`, address: null, status })

  test("本部管理者で有効な店舗が1件なら初期選択する", () => {
    assert.deepEqual(invitationBranchChoice({ inviterRole: "HQ_ADMIN", branches: [branch("21")] }),
      { branches: [branch("21")], defaultBranchId: "21", notice: "single" })
    // 無効な店舗は数えない
    assert.equal(invitationBranchChoice({ inviterRole: "HQ_ADMIN", branches: [branch("21"), branch("22", "INACTIVE")] })
      .defaultBranchId, "21")
  })

  test("本部管理者で複数の店舗があれば利用者が選ぶ", () => {
    const choice = invitationBranchChoice({ inviterRole: "HQ_ADMIN", branches: [branch("21"), branch("22")] })
    assert.equal(choice.defaultBranchId, "")
    assert.equal(choice.notice, null)
    assert.equal(choice.branches.length, 2)
  })

  test("選べる店舗がなければ案内する", () => {
    for (const inviterRole of ["HQ_ADMIN", "MEMBER", undefined]) {
      assert.deepEqual(invitationBranchChoice({ inviterRole, branches: [] }), { branches: [], defaultBranchId: "", notice: "none" })
      assert.equal(invitationBranchChoice({ inviterRole, branches: [branch("9", "INACTIVE")] }).notice, "none")
    }
  })

  test("一般社員は所属店舗が1件でも店長権限を確定できないため自動では選ばない", () => {
    assert.deepEqual(invitationBranchChoice({ inviterRole: "MEMBER", branches: [branch("21")] }),
      { branches: [branch("21")], defaultBranchId: "", notice: "managerOnly" })
    // 権限を確認できない（読込中・不明）ときも自動では選ばない
    assert.equal(invitationBranchChoice({ inviterRole: undefined, branches: [branch("21")] }).defaultBranchId, "")
  })

  function renderForm(language, props) {
    return inLanguage(language, () => renderToStaticMarkup(h(I18nextProvider, { i18n }, h(InvitationForm, {
      branches: [branch("21")], onSubmit: async () => ({ ok: true }), onCancel: () => {}, ...props,
    }))))
  }

  test("初期選択した店舗を選択済みとして表示し、必須項目を示す", async () => {
    const html = await renderForm("ja", { defaultBranchId: "21", branchNotice: "single" })
    // 選択の初期値は React Hook Form の defaultValues で入る（サーバー描画には selected が出ないため、受け渡しを確かめる）
    assert.match(html, /<option value="21">店舗21<\/option>/)
    assert.match(html, /招待できる店舗は1件のため、選択済みです。/)
    const form = read("features/organization/components/InvitationForm.jsx")
    assert.match(form, /branchId: defaultBranchId,/)
    // 本部管理者は店長・スタッフの両方を選べる。管理権限を初期選択しない
    assert.match(form, /branchRole: staffOnly \? "STAFF" : "",/)
    assert.match(html, /<option value="MANAGER">店長<\/option>/)
    assert.match(html, /<option value="">権限を選択してください<\/option>/)
    assert.match(html, /<option value="HQ_ADMIN">本部管理者<\/option>/)
    assert.ok((html.match(/aria-required="true"|required=""/g) ?? []).length >= 3)
  })

  test("店長（一般社員）はスタッフとしてのみ招待でき、店舗は自分で選ぶ", async () => {
    const html = await renderForm("ko", { staffOnly: true, branchNotice: "managerOnly" })
    assert.doesNotMatch(html, /value="MANAGER"/)
    assert.doesNotMatch(html, /value="HQ_ADMIN"/)
    assert.match(html, /<option value="STAFF">직원<\/option>/)
    assert.match(html, /<option value="">매장을 선택해 주세요<\/option>/)
    assert.match(html, /점장으로 소속된 매장에만 초대할 수 있습니다/)
    assert.match(html, /점장은 자신이 점장으로 소속된 매장에 직원으로만 초대할 수 있습니다/)
  })

  test("選べる店舗がなければ発行ボタンを押せない", async () => {
    const html = await renderForm("ja", { branches: [], branchNotice: "none" })
    assert.match(html, /role="alert"[^>]*>招待先として選べる店舗がありません/)
    assert.match(html, /<button[^>]*type="submit"[^>]*disabled=""/)
    // 選べる店舗があるときは押せる
    const enabled = await renderForm("ja", {})
    assert.doesNotMatch(enabled, /<button[^>]*type="submit"[^>]*disabled=""/)
  })

  test("権限の意味を文言で説明する（内部の enum を表示しない）", async () => {
    for (const language of ["ja", "ko"]) {
      const html = await renderForm(language, {})
      assert.doesNotMatch(html.replace(/value="[A-Z_]+"/g, ""), /\b(HQ_ADMIN|MEMBER|MANAGER|STAFF)\b/, language)
    }
  })

  test("サーバーの招待権限（本部管理者は店長・スタッフ、店長はスタッフのみ）を画面で広げない", () => {
    const form = read("features/organization/components/InvitationForm.jsx")
    assert.match(form, /\{!staffOnly && <option value="MANAGER">/)
    assert.match(form, /\{!staffOnly && <option value="HQ_ADMIN">/)
    const page = read("features/organization/pages/InvitationManagePage.jsx")
    assert.match(page, /staffOnly=\{role\.role !== "HQ_ADMIN"\}/)
    assert.match(page, /key=\{contextKey\}/)
  })
})

describe("招待の状態と一覧", () => {
  test("期限切れはサーバーの expired フラグだけで判定する", () => {
    assert.equal(invitationDisplayStatus({ status: "PENDING", expired: true }), "EXPIRED")
    assert.equal(invitationDisplayStatus({ status: "PENDING", expired: false }), "PENDING")
    assert.equal(invitationDisplayStatus({ status: "ACCEPTED", expired: true }), "ACCEPTED")
    assert.equal(invitationDisplayStatus({ status: "REVOKED", expired: true }), "REVOKED")
  })

  test("招待の状態ごとに別の色と既存の文言キーを使い、不明な状態は中立色", () => {
    const models = ["PENDING", "ACCEPTED", "REVOKED", "EXPIRED"].map(status => statusBadgeModel("invitation", status))
    assert.deepEqual(models.map(model => model.tone), ["blue", "green", "gray", "red"])
    assert.deepEqual(models.map(model => model.labelKey), ["PENDING", "ACCEPTED", "REVOKED", "EXPIRED"]
      .map(status => `organization.invitations.status.${status}`))
    for (const status of ["FUTURE", "APPROVED", null, "toString"]) {
      assert.deepEqual(statusBadgeModel("invitation", status), { known: false, tone: "neutral", labelKey: "common.unknownStatus" })
    }
    // 既存の業務・割当の状態は変えない
    assert.equal(statusBadgeModel("assignment", "PENDING").known, false)
    assert.equal(statusBadgeModel("assignment", "APPROVED").tone, "green")
  })

  const context = { userId: "3", tenantId: "7" }
  const page = {
    items: [
      { id: "1", email: "a@example.com", status: "PENDING", expired: false, expiresAt: "2026-12-22T03:00:00Z" },
      { id: "2", email: "b@example.com", status: "PENDING", expired: true, expiresAt: "2026-12-20T03:00:00Z" },
      { id: "3", email: "c@example.com", status: "ACCEPTED", expired: false, expiresAt: "2026-12-21T03:00:00Z" },
      { id: "4", email: "d@example.com", status: "REVOKED", expired: false, expiresAt: "2026-12-21T03:00:00Z" },
    ],
    page: 0, size: 20, totalPages: 1, totalElements: 4,
  }

  function renderPage(language, { role = "HQ_ADMIN", branches = [{ id: "21", name: "新宿店", address: null, status: "ACTIVE" }],
    branchError = false } = {}) {
    const client = new QueryClient({ defaultOptions: { queries: { retryOnMount: false, enabled: false } } })
    client.setQueryData(myTenantsQueryOptions(null, context.userId).queryKey,
      [{ tenantId: "7", name: "A社", membershipId: "5", role }])
    const branchKey = activeBranchOptions(null, context).queryKey
    if (branchError) {
      const query = client.getQueryCache().build(client, { queryKey: branchKey })
      query.setState({ status: "error", error: Object.assign(new Error("failed"), { status: 500 }), fetchStatus: "idle" })
    } else client.setQueryData(branchKey, branches)
    client.setQueryData(invitationListOptions(null, context, { branchId: "", status: "", page: 0 }).queryKey, page)
    const routes = h(Routes, null, h(Route, { element: h(Outlet, { context }) },
      h(Route, { path: "/organization/invitations", element: h(InvitationManagePage) })))
    return inLanguage(language, () => renderToStaticMarkup(h(I18nextProvider, { i18n },
      h(QueryClientProvider, { client }, h(MemoryRouter, { initialEntries: ["/organization/invitations"] }, routes)))))
  }

  for (const [language, labels] of [
    ["ja", ["招待中", "期限切れ", "承諾済み", "取消済み"]],
    ["ko", ["초대 중", "기간 만료", "수락 완료", "취소 완료"]],
  ]) {
    test(`一覧の状態をバッジで表示し、既存の状態の絞り込みを保つ（${language}）`, async () => {
      const html = await renderPage(language)
      const badges = [...html.matchAll(/data-tone="(\w+)">([^<]+)</g)].map(match => [match[1], match[2]])
      assert.deepEqual(badges, [["blue", labels[0]], ["red", labels[1]], ["green", labels[2]], ["gray", labels[3]]])
      assert.deepEqual([...html.matchAll(/<option value="(PENDING|ACCEPTED|REVOKED)">/g)].map(match => match[1]),
        ["PENDING", "ACCEPTED", "REVOKED"])
      assert.doesNotMatch(html, /value="EXPIRED"/)
    })
  }

  test("店舗の取得に失敗したら招待の入力を出さず、店舗0件とは扱わない", async () => {
    const html = await renderPage("ja", { branchError: true })
    assert.doesNotMatch(html, />スタッフ招待<\/button>/)
    assert.doesNotMatch(html, /招待先として選べる店舗がありません/)
    const ok = await renderPage("ja")
    assert.match(ok, />スタッフ招待<\/button>/)
  })

  test("会社・利用者が変わったら前の会社の招待リンク・入力・絞り込みを残さない", () => {
    const source = read("features/organization/pages/InvitationManagePage.jsx")
    const reset = source.slice(source.indexOf("if (shownContextKey !== contextKey)"), source.indexOf("const visibleIssued"))
    for (const call of ["setIssued(null)", "setShowForm(false)", "setSelectedStatus(\"\")", "setSelectedBranchId(\"\")",
      "setPage(0)", "setRevokeTargetId(null)"]) assert.ok(reset.includes(call), call)
    assert.match(source, /const visibleIssued = issuedInvitationFor\(issued, context\)/)
    assert.match(source, /const origin = \{ userId: context\.userId, tenantId: context\.tenantId \}/)
  })
})

describe("文言（日本語・韓国語）", () => {
  const added = [
    "community.translation.machineLanguage", "community.translation.actions.translate",
    "community.translation.actions.translating", "community.translation.actions.showTranslation",
    "community.translation.translatingNotice", "community.translation.sourceUpdated", "community.translation.retry",
    "organization.invitations.issued.title", "organization.invitations.issued.recipient",
    "organization.invitations.issued.link", "organization.invitations.issued.copy",
    "organization.invitations.issued.copied", "organization.invitations.issued.copyFailed",
    "organization.invitations.issued.howToTitle", "organization.invitations.issued.howTo.share",
    "organization.invitations.issued.howTo.signIn", "organization.invitations.issued.howTo.noAccount",
    "organization.invitations.issued.onceNotice", "organization.invitations.issued.close",
    "organization.invitations.form.roleHelp.tenant.MEMBER", "organization.invitations.form.roleHelp.tenant.HQ_ADMIN",
    "organization.invitations.form.roleHelp.branch.none", "organization.invitations.form.roleHelp.branch.MANAGER",
    "organization.invitations.form.roleHelp.branch.STAFF", "organization.invitations.form.roleHelp.staffOnly",
    "organization.invitations.form.branchNotice.single", "organization.invitations.form.branchNotice.none",
    "organization.invitations.form.branchNotice.managerOnly",
  ]

  test("追加した文言はどちらの言語にもあり、キーのまま表示されない", () => {
    for (const language of ["ja", "ko"]) {
      const t = i18n.getFixedT(language)
      for (const key of added) {
        const value = t(key, { language: "X", email: "x@example.com" })
        assert.equal(typeof value, "string")
        assert.notEqual(value, key, `${language}: ${key}`)
        assert.ok(value.trim().length > 0, `${language}: ${key}`)
      }
    }
  })

  test("指定の文言を使う", () => {
    const expected = {
      ja: {
        "organization.invitations.issued.copy": "招待リンクをコピー",
        "organization.invitations.issued.copied": "招待リンクをコピーしました。",
        "organization.invitations.issued.copyFailed": "招待リンクをコピーできませんでした。手動でコピーしてください。",
        "community.translation.showOriginal": "原文を表示",
        "community.translation.actions.showTranslation": "翻訳文を表示",
        "community.translation.retry": "再試行",
        "community.translation.machine": "機械翻訳",
      },
      ko: {
        "organization.invitations.issued.copy": "초대 링크 복사",
        "organization.invitations.issued.copied": "초대 링크를 복사했습니다.",
        "organization.invitations.issued.copyFailed": "초대 링크를 복사하지 못했습니다. 직접 복사해 주세요.",
        "community.translation.showOriginal": "원문 보기",
        "community.translation.actions.showTranslation": "번역문 보기",
        "community.translation.retry": "다시 시도",
        "community.translation.machine": "기계 번역",
      },
    }
    for (const [language, entries] of Object.entries(expected)) {
      const t = i18n.getFixedT(language)
      for (const [key, value] of Object.entries(entries)) assert.equal(t(key), value, `${language}: ${key}`)
    }
  })

  test("追加した画面の部品に日本語・韓国語を直接書かない", () => {
    for (const file of ["features/community/components/TranslatableContent.jsx",
      "features/community/components/PostTranslation.jsx", "features/community/components/CommentTranslation.jsx",
      "features/organization/components/IssuedInvitationLink.jsx"]) {
      const code = read(file).split("\n").filter(line => !line.trim().startsWith("//")).join("\n")
      assert.doesNotMatch(code, /[\u3040-\u30ff\u4e00-\u9fff\uac00-\ud7af]/, file)
    }
  })

  test("ja と ko の招待・翻訳の文言のキーがそろっている", () => {
    for (const file of ["common.json", "community.json"]) {
      const keys = language => flatten(JSON.parse(readFileSync(new URL(`../src/i18n/locales/${language}/${file}`, import.meta.url))))
        .map(([key]) => key).filter(key => key.includes("invitations") || key.includes("translation")).sort()
      assert.deepEqual(keys("ja"), keys("ko"), file)
    }
  })
})
