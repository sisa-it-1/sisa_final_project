import assert from "node:assert/strict"
import { readFileSync } from "node:fs"
import { describe, test } from "node:test"
import { createTaskApi } from "../src/features/task/lib/taskApiContract.js"
import {
  TASK_TRANSLATION_LANGUAGES,
  currentTaskTranslation,
  getTaskTranslationErrorKey,
  hasNewerTaskSource,
  initialTranslationLanguage,
  requestTaskTranslation,
  taskTranslationSource,
} from "../src/features/task/lib/taskTranslation.js"
import { createActionGate } from "../src/features/reports/lib/reportMutationOutcome.js"
import jaCommon from "../src/i18n/locales/ja/common.json" with { type: "json" }
import koCommon from "../src/i18n/locales/ko/common.json" with { type: "json" }

const read = path => readFileSync(new URL(`../src/${path}`, import.meta.url), "utf8")
const lookup = (locale, key) => key.split(".").reduce((value, part) => value?.[part], locale)

function fixture(response) {
  const calls = []
  const client = { post: (...args) => { calls.push(args); return Promise.resolve(response) } }
  return { api: createTaskApi(client), calls }
}

const taskResponse = { taskId: 300, sourceVersion: 2, targetLanguage: "ko", translatedTitle: "[ko] 清掃", translatedContent: "[ko] 本文" }
const assignmentResponse = { ...taskResponse, assignmentId: 301 }

// 本社の業務詳細と割当詳細で表示中の原文
const taskDetail = { id: "300", version: 2, title: "清掃", content: "本文" }
const assignmentDetail = { id: "301", taskId: "300", version: 7, taskVersion: 2, title: "清掃", content: "本文" }

const taskResult = { tenantId: "10", taskId: "300", assignmentId: null, sourceVersion: 2, targetLanguage: "ko", translatedTitle: "[ko] 清掃", translatedContent: "[ko] 本文" }
const assignmentResult = { ...taskResult, assignmentId: "301" }
const taskShown = { tenantId: "10", ...taskTranslationSource("task", taskDetail), targetLanguage: "ko" }
const assignmentShown = { tenantId: "10", ...taskTranslationSource("assignment", assignmentDetail), targetLanguage: "ko" }

describe("業務指示の翻訳 API（TRN-API-04/05）", () => {
  test("業務・割当の翻訳は POST .../translations に言語だけを送る", async () => {
    const task = fixture(taskResponse)
    await task.api.translateTask("10", "300", "ko")
    assert.deepEqual(task.calls[0], ["/tenants/10/tasks/300/translations", { targetLanguage: "ko" }, { signal: undefined }])

    const assignment = fixture(assignmentResponse)
    const signal = new AbortController().signal
    await assignment.api.translateAssignment(10, "301", "en", signal)
    assert.deepEqual(assignment.calls[0], ["/tenants/10/assignments/301/translations", { targetLanguage: "en" }, { signal }])
  })

  test("対応していない言語や不正な ID は送信しない", async () => {
    const { api, calls } = fixture(taskResponse)
    for (const language of ["zh", "KO", "", null, undefined]) {
      await assert.rejects(api.translateTask(10, 300, language), TypeError)
    }
    await assert.rejects(api.translateTask("9223372036854775808", 300, "ko"), TypeError)
    await assert.rejects(api.translateAssignment(10, "1/2", "ko"), TypeError)
    assert.equal(calls.length, 0)
  })

  test("応答の ID は文字列にそろえ、業務の応答の assignmentId は null、本文がなければ null", async () => {
    assert.deepEqual(await fixture(taskResponse).api.translateTask(10, 300, "ko"), {
      taskId: "300", assignmentId: null, sourceVersion: 2, targetLanguage: "ko",
      translatedTitle: "[ko] 清掃", translatedContent: "[ko] 本文",
    })
    const noContent = await fixture({ ...assignmentResponse, translatedContent: null }).api.translateAssignment(10, 301, "ko")
    assert.equal(noContent.assignmentId, "301")
    assert.equal(noContent.translatedContent, null)
    const missingContent = { ...taskResponse }
    delete missingContent.translatedContent
    assert.equal((await fixture(missingContent).api.translateTask(10, 300, "ko")).translatedContent, null)
  })

  test("不完全な応答は翻訳として扱わない", async () => {
    const invalid = [
      null,
      { ...taskResponse, translatedTitle: "" },
      { ...taskResponse, translatedTitle: null },
      { ...taskResponse, translatedContent: 1 },
      { ...taskResponse, sourceVersion: -1 },
      { ...taskResponse, sourceVersion: undefined },
      { ...taskResponse, targetLanguage: "zh" },
      { ...taskResponse, taskId: Number.MAX_SAFE_INTEGER + 2 },
    ]
    for (const response of invalid) {
      await assert.rejects(fixture(response).api.translateTask(10, 300, "ko"), TypeError)
    }
    // 割当の応答には assignmentId が必要
    await assert.rejects(fixture(taskResponse).api.translateAssignment(10, 301, "ko"), TypeError)
  })

  test("要求に使った会社を結果に記録し、業務・割当で呼ぶ API を分ける", async () => {
    const calls = []
    const api = {
      translateTask: async (...args) => { calls.push(["task", ...args]); return { taskId: "300", assignmentId: null } },
      translateAssignment: async (...args) => { calls.push(["assignment", ...args]); return { taskId: "300", assignmentId: "301" } },
    }
    assert.equal((await requestTaskTranslation(api, { kind: "task", tenantId: 10, id: "300", targetLanguage: "ja" })).tenantId, "10")
    assert.equal((await requestTaskTranslation(api, { kind: "assignment", tenantId: "10", id: "301", targetLanguage: "ko" })).assignmentId, "301")
    assert.deepEqual(calls.map(call => call.slice(0, 4)), [["task", 10, "300", "ja"], ["assignment", "10", "301", "ko"]])
  })
})

describe("業務指示の翻訳の表示条件", () => {
  test("言語は韓国語・日本語・英語で、最初の言語は画面の言語に合わせる", () => {
    assert.deepEqual([...TASK_TRANSLATION_LANGUAGES], ["ko", "ja", "en"])
    assert.equal(initialTranslationLanguage("ko"), "ko")
    assert.equal(initialTranslationLanguage("ja"), "ja")
    assert.equal(initialTranslationLanguage(undefined), "ja")
  })

  test("割当画面では割当の version ではなく業務の taskVersion を原文の version にする", () => {
    assert.deepEqual(taskTranslationSource("task", taskDetail), { taskId: "300", assignmentId: null, sourceVersion: 2 })
    assert.deepEqual(taskTranslationSource("assignment", assignmentDetail), { taskId: "300", assignmentId: "301", sourceVersion: 2 })
    // 割当の version（7）と一致しても、業務の version と違えば表示しない
    assert.equal(currentTaskTranslation({ ...assignmentResult, sourceVersion: 7 }, assignmentShown), null)
  })

  test("会社・業務・割当・version・言語がすべて一致するときだけ表示する", () => {
    assert.equal(currentTaskTranslation(taskResult, taskShown), taskResult)
    assert.equal(currentTaskTranslation(assignmentResult, assignmentShown), assignmentResult)
    // 数値と文字列でも同じ値なら一致とみなす
    assert.equal(currentTaskTranslation(taskResult, { ...taskShown, tenantId: 10, taskId: 300, sourceVersion: "2" }), taskResult)
  })

  test("会社を切り替えた後・別の業務や割当・別の言語・古い version の結果は表示しない", () => {
    assert.equal(currentTaskTranslation(null, taskShown), null)
    assert.equal(currentTaskTranslation(taskResult, { ...taskShown, tenantId: "20" }), null)
    assert.equal(currentTaskTranslation({ ...taskResult, tenantId: undefined }, taskShown), null)
    assert.equal(currentTaskTranslation(taskResult, { ...taskShown, taskId: "301" }), null)
    assert.equal(currentTaskTranslation(assignmentResult, { ...assignmentShown, assignmentId: "302" }), null)
    // 業務画面の結果を割当画面に、割当画面の結果を業務画面に出さない
    assert.equal(currentTaskTranslation(taskResult, assignmentShown), null)
    assert.equal(currentTaskTranslation(assignmentResult, taskShown), null)
    assert.equal(currentTaskTranslation(taskResult, { ...taskShown, targetLanguage: "en" }), null)
    assert.equal(currentTaskTranslation(taskResult, { ...taskShown, sourceVersion: 3 }), null)
    assert.equal(currentTaskTranslation(taskResult, { ...taskShown, sourceVersion: null }), null)
    assert.equal(currentTaskTranslation({ ...taskResult, translatedTitle: null }, taskShown), null)
  })

  test("本文のない業務も翻訳したタイトルを表示できる", () => {
    const titleOnly = { ...taskResult, translatedContent: null }
    assert.equal(currentTaskTranslation(titleOnly, taskShown), titleOnly)
  })

  test("翻訳した原文が新しいときだけ再読み込みを案内し、再読み込み後に version が一致すれば結果を使う", () => {
    const newer = { ...assignmentResult, sourceVersion: 3 }
    assert.equal(hasNewerTaskSource(newer, assignmentShown), true)
    assert.equal(currentTaskTranslation(newer, assignmentShown), null)
    // 最新の業務を読み込んだ後（taskVersion 3）は、同じ結果をそのまま表示できる。再翻訳はしない
    const reloaded = { tenantId: "10", ...taskTranslationSource("assignment", { ...assignmentDetail, taskVersion: 3 }), targetLanguage: "ko" }
    assert.equal(currentTaskTranslation(newer, reloaded), newer)
    assert.equal(hasNewerTaskSource(newer, reloaded), false)

    // 古い結果・別の会社・別の割当・別の言語では案内しない
    assert.equal(hasNewerTaskSource({ ...assignmentResult, sourceVersion: 1 }, assignmentShown), false)
    assert.equal(hasNewerTaskSource(newer, { ...assignmentShown, tenantId: "20" }), false)
    assert.equal(hasNewerTaskSource(newer, { ...assignmentShown, assignmentId: "302" }), false)
    assert.equal(hasNewerTaskSource(newer, { ...assignmentShown, targetLanguage: "ja" }), false)
    assert.equal(hasNewerTaskSource({ ...newer, sourceVersion: "9223372036854775807" }, assignmentShown), false)
    assert.equal(hasNewerTaskSource(null, assignmentShown), false)
  })

  test("エラーコードを翻訳・業務の文言に対応させる", () => {
    assert.equal(getTaskTranslationErrorKey({ code: "TRN_LANGUAGE_UNSUPPORTED" }), "task.translation.errors.TRN_LANGUAGE_UNSUPPORTED")
    assert.equal(getTaskTranslationErrorKey({ code: "TRN_RATE_LIMITED" }), "task.translation.errors.TRN_RATE_LIMITED")
    assert.equal(getTaskTranslationErrorKey({ code: "TRN_PROVIDER_UNAVAILABLE" }), "task.translation.errors.TRN_PROVIDER_UNAVAILABLE")
    // Redis の障害は翻訳サービスを使えない案内にする
    assert.equal(getTaskTranslationErrorKey({ code: "TRN_RATE_LIMIT_UNAVAILABLE" }), "task.translation.errors.TRN_PROVIDER_UNAVAILABLE")
    assert.equal(getTaskTranslationErrorKey({ code: "TASK_ACCESS_DENIED" }), "task.errors.forbidden")
    assert.equal(getTaskTranslationErrorKey({ code: "TASK_NOT_FOUND" }), "task.errors.notFound")
    assert.equal(typeof getTaskTranslationErrorKey({ kind: "network" }), "string")
  })

  test("翻訳の文言が日本語・韓国語の両方にある", () => {
    const keys = ["language", "translate", "translating", "machine", "showOriginal", "failed", "title", "content", "sourceUpdated", "reload"]
      .map(key => `task.translation.${key}`)
    for (const code of TASK_TRANSLATION_LANGUAGES) keys.push(`task.translation.languages.${code}`)
    for (const code of ["TRN_LANGUAGE_UNSUPPORTED", "TRN_RATE_LIMITED", "TRN_PROVIDER_UNAVAILABLE"]) {
      keys.push(`task.translation.errors.${code}`)
    }
    for (const key of keys) {
      for (const [name, locale] of [["ja", jaCommon], ["ko", koCommon]]) {
        const value = lookup(locale, key)
        assert.ok(typeof value === "string" && value.trim(), `${name}: ${key}`)
      }
    }
  })
})

describe("業務指示の翻訳の重複防止と画面への組み込み", () => {
  test("ゲートは完了するまで2件目を通さず、成功・失敗のどちらでも解除すれば再度翻訳できる", () => {
    const gate = createActionGate()
    assert.equal(gate.enter(), true)
    assert.equal(gate.enter(), false)
    assert.equal(gate.busy, true)
    gate.leave()
    assert.equal(gate.enter(), true)
  })

  test("連続クリック・翻訳中の言語変更で重複して送らず、自動で再送・再翻訳しない", () => {
    const component = read("features/task/components/TaskTranslation.jsx")
    assert.match(component, /retry: false/)
    assert.match(component, /useState\(\(\) => createActionGate\(\)\)/)
    assert.match(component, /onSettled: \(\) => gate\.leave\(\)/)
    assert.match(component, /if \(!scope\.ready \|\| !gate\.enter\(\)\) return\s*\n\s*translate\.mutate\(/)
    assert.equal(component.match(/translate\.mutate\(/g).length, 1)
    assert.doesNotMatch(component, /useEffect/)
    assert.match(component, /onChange=\{changeLanguage\}\s*\n\s*disabled=\{translate\.isPending\}/)
    assert.match(component, /function changeLanguage\(event\) \{[\s\S]*?if \(gate\.busy\) return[\s\S]*?setLanguage\(event\.target\.value\)\s*\n\s*translate\.reset\(\)/)
    // 会社は画面の認証済みコンテキストから取り、要求に使った会社を結果と照合する
    assert.match(component, /const scope = taskQueryScope\(context\)/)
    assert.match(component, /tenantId: scope\.tenantId,\s*\n\s*\.\.\.taskTranslationSource\(kind, detail\)/)
    assert.match(component, /const sourceUpdated = hasNewerTaskSource\(translate\.data, shown\)/)
    assert.match(component, /onClick=\{onReload\}/)
  })

  test("業務詳細・割当詳細に翻訳を出し、会社・利用者・ID が変われば画面ごと作り直す", () => {
    for (const [page, kind, key] of [
      ["features/task/pages/TaskDetailPage.jsx", "task", "taskId"],
      ["features/task/pages/AssignmentDetailPage.jsx", "assignment", "assignmentId"],
    ]) {
      const source = read(page)
      assert.match(source, new RegExp(`key=\\{JSON\\.stringify\\(\\[context\\?\\.userId, context\\?\\.tenantId, ${key}\\]\\)\\}`))
      assert.match(source, new RegExp(`<TaskTranslation kind="${kind}" context=\\{context\\} detail=\\{state\\.detail\\}`))
      // 再読み込みは既存の詳細の取り直しだけで、翻訳 API は呼ばない
      assert.match(source, /onReload=\{\(\) => flow\.reload\(query\.refetch\)\} reloading=/)
      // アクセスが拒否された詳細では翻訳も出さない
      assert.match(source, /\{!hidden && <TaskTranslation/)
    }
  })

  test("既存の業務の修正・配布・取消と、割当の担当変更・報告への導線を残す", () => {
    const taskPage = read("features/task/pages/TaskDetailPage.jsx")
    for (const call of ["updateTask.mutateAsync", "publishTask.mutateAsync", "cancelTask.mutateAsync"]) {
      assert.ok(taskPage.includes(call), call)
    }
    const assignmentPage = read("features/task/pages/AssignmentDetailPage.jsx")
    assert.ok(assignmentPage.includes("updateAssignee.mutateAsync"))
    assert.match(assignmentPage, /reportSubmitPath\(assignment\)/)
    assert.match(assignmentPage, /reportHistoryPath\(assignment\)/)
    // 担当変更は割当の version を使い続ける
    assert.match(assignmentPage, /version: assignment\.version,/)
  })
})
