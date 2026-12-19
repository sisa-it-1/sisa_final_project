import { taskQueryScope } from "../../task/lib/taskQueryScope.js"
import { dashboardQueryScope } from "../../dashboard/lib/dashboardQueryScope.js"

const LONG_MAX = 9223372036854775807n

// URL の assignmentId を精度を失わない Long 文字列として受け取る。不正なら null
export function parseAssignmentParam(raw) {
  if (typeof raw !== "string") return null
  if (!/^[1-9]\d{0,18}$/.test(raw) || BigInt(raw) > LONG_MAX) return null
  return raw
}

// 割当詳細から報告画面の表示モードを決める。
// canSubmit は表示用の判定で、提出時にサーバーが権限・状態・version を再確認する
export function reportAssignmentMode(assignment) {
  const status = assignment?.status
  if (assignment?.canSubmit === true) {
    if (status === "ASSIGNED") return "submit"
    if (status === "REJECTED") return "resubmit"
  }
  if (status === "IN_REVIEW") return "inReview"
  if (status === "APPROVED") return "approved"
  if (status === "CANCELLED") return "cancelled"
  return "notAllowed"
}

// 最新の割当詳細の version を JSON 数値として安全に送れるときだけ返す。それ以外は null
export function assignmentVersionNumber(assignment) {
  const value = assignment?.version
  if (typeof value !== "number" && typeof value !== "string") return null
  if (!/^(0|[1-9]\d*)$/.test(String(value))) return null
  const number = Number(value)
  return Number.isSafeInteger(number) ? number : null
}

// 提出 DTO を組み立てる。assignmentVersion は最新の割当詳細の値だけを使う
export function buildSubmitRequest({ memo, photos, assignment }) {
  const assignmentVersion = assignmentVersionNumber(assignment)
  if (assignmentVersion === null) throw new TypeError("Invalid assignment version")
  return {
    memo: memo.trim(),
    attachmentIds: photos.map(photo => photo.id),
    assignmentVersion,
  }
}

// 提出・承認・却下で変わる割当(一覧・詳細)とダッシュボードのキー。
// キーの形はそれぞれの機能のスコープ関数に任せ、ここでは組み立て直さない
export function reportRelatedKeys(context) {
  const task = taskQueryScope(context)
  const dashboard = dashboardQueryScope(context)
  return [
    ...(task.ready ? [task.assignmentsKey] : []),
    ...(dashboard.ready ? [dashboard.key] : []),
  ]
}

// クリック時点で固定したキーだけを無効化する
export function invalidateRelated(queryClient, keys) {
  for (const queryKey of keys) queryClient.invalidateQueries({ queryKey })
}
