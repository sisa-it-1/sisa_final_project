import assert from "node:assert/strict"
import { existsSync, readdirSync, readFileSync } from "node:fs"
import { registerHooks } from "node:module"
import { test } from "node:test"
import { onlineManager, QueryClient, QueryClientProvider } from "@tanstack/react-query"
import { createElement as h } from "react"
import { renderToStaticMarkup } from "react-dom/server"
import { MemoryRouter, Outlet, Route, Routes } from "react-router"
import { I18nextProvider } from "react-i18next"
import { transformWithOxc } from "vite"
import { formatDateTime } from "../src/lib/formatDateTime.js"
import { taskQueryScope } from "../src/features/task/lib/taskQueryScope.js"
import { INITIAL_TASK_LIST, taskListParams } from "../src/features/task/lib/taskListState.js"
import { reportQueryScope } from "../src/features/reports/lib/reportQueryScope.js"

globalThis.document = { documentElement: {} }
Object.defineProperty(globalThis, "localStorage", {
  configurable: true,
  value: { getItem: () => null, setItem: () => {} },
})
onlineManager.setOnline(false)
const { default: i18n, i18nReady } = await import("../src/i18n/index.js")
await i18nReady

// Compile JSX for Node's server renderer, using the same alias rules as the app.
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
const [{ default: AssignmentListPage }, { default: AssignmentDetailPage }, { default: TaskDetailPage },
  { default: ReportPage }, { default: ReportDetail }] = await Promise.all([
  import("../src/features/task/pages/AssignmentListPage.jsx"),
  import("../src/features/task/pages/AssignmentDetailPage.jsx"),
  import("../src/features/task/pages/TaskDetailPage.jsx"),
  import("../src/pages/ReportPage.jsx"),
  import("../src/features/reports/components/ReportDetail.jsx"),
])
hooks.deregister()

const context = { userId: "3", tenantId: "7" }
const taskScope = taskQueryScope(context)
const reportScope = reportQueryScope(context)
const assignment = {
  id: "10", version: 1, taskVersion: 1, branchId: "21", title: "原文 제목",
  content: "内容 원문", dueAt: "2026-12-24T10:08:00", status: "REJECTED",
  overdue: true, canSubmit: true,
}
const approved = {
  id: "31", status: "APPROVED", revisionNo: 2, submittedAt: "2026-12-24T01:08:00Z",
  memo: "Report 작성 원문", attachments: [],
}
const rejected = {
  ...approved, id: "32", status: "REJECTED", revisionNo: 1, rejectionReason: "理由 원문",
}

function render(path, element, routePath = path.split("?")[0]) {
  const client = new QueryClient()
  client.setQueryData([...taskScope.assignmentsKey, "list", taskListParams(INITIAL_TASK_LIST)], {
    items: [assignment], page: 0, size: 20, totalElements: 21, totalPages: 2,
  })
  client.setQueryData([...taskScope.assignmentsKey, "detail", assignment.id], assignment)
  client.setQueryData([...taskScope.tasksKey, "detail", "20"], { ...assignment, status: "DRAFT" })
  client.setQueryData(reportScope.historyKey(assignment.id, 0), { items: [approved, rejected], totalPages: 2 })
  client.setQueryData(reportScope.detailKey(rejected.id), rejected)
  const routes = h(Routes, null, h(Route, { element: h(Outlet, { context }) }, h(Route, { path: routePath, element })))

  return renderToStaticMarkup(h(I18nextProvider, { i18n },
    h(QueryClientProvider, { client }, h(MemoryRouter, { initialEntries: [path] }, routes))))
}

for (const language of ["ja", "ko"]) {
  const ja = language === "ja"

  test(`${language} assignment list and detail show localized status, date and paging with original data`, async () => {
    await i18n.changeLanguage(language)
    const list = render("/assignments", h(AssignmentListPage))
    const detail = render("/assignments/10", h(AssignmentDetailPage), "/assignments/:assignmentId")
    assert.ok(list.includes(ja ? "店舗に割り当てられた業務を確認します。" : "지점에 할당된 업무를 조회합니다."))
    assert.ok(list.includes(ja ? "次へ" : "다음"))
    assert.ok(list.includes(`value="REJECTED">${ja ? "差し戻し" : "반려"}</option>`))
    assert.ok(detail.includes(ja ? "割当業務詳細" : "할당 업무 상세"))
    assert.ok(detail.includes(ja ? "期限超過" : "기한 초과"), "the existing overdue flag still controls the display")
    assert.ok(detail.includes(ja ? "報告の再提出" : "보고 재제출"))
    assert.ok(detail.includes("内容 원문"))
    for (const html of [list, detail]) {
      assert.ok(html.includes("原文 제목"))
      assert.ok(html.includes(formatDateTime(assignment.dueAt, language)))
      assert.ok(!html.includes(assignment.dueAt))
      assert.ok(!html.includes(ja ? "할당 업무" : "割当業務"))
    }
  })

  test(`${language} task detail translates status while retaining the original datetime-local input`, async () => {
    await i18n.changeLanguage(language)
    const html = render("/tasks/20", h(TaskDetailPage), "/tasks/:taskId")
    assert.ok(html.includes(ja ? "業務詳細" : "업무 상세"))
    assert.ok(html.includes(ja ? "下書き" : "임시저장"))
    assert.ok(html.includes('type="datetime-local"'))
    assert.ok(html.includes('value="2026-12-24T10:08"'))
  })

  test(`${language} report form, history, review search and detail render without raw keys or statuses`, async () => {
    await i18n.changeLanguage(language)
    const page = render("/app/reports?assignmentId=10", h(ReportPage))
    const detail = render("/detail", h(ReportDetail, { scope: reportScope, reportId: rejected.id }))
    for (const text of ja
      ? ["報告の再提出", "報告履歴", "承認済み", "差し戻し", "第2版", "前へ", "次へ", "検索"]
      : ["보고 재제출", "보고 이력", "승인 완료", "반려", "2차 보고", "이전", "다음", "검색"]) {
      assert.ok(page.includes(text), text)
    }
    assert.ok(page.includes("原文 제목"))
    assert.ok(detail.includes("Report 작성 원문"))
    assert.ok(detail.includes("理由 원문"))
    assert.ok(detail.includes(formatDateTime(rejected.submittedAt, language)))
    assert.doesNotMatch(page + detail, /reports\.[\w.]+|>APPROVED<|>REJECTED</)
  })
}
