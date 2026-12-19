import { getApiErrorKey } from "../../../api/errorMessages.js"

// Backend ReportErrorCode → reportFlow の文言。ここにないコードは共通の対応表に任せる
const REPORT_ERROR_CODES = Object.freeze([
  "RPT_STATE_CONFLICT",
  "RPT_ATTACHMENT_CONFLICT",
  "RPT_FILE_INVALID",
  "RPT_FILE_TOO_LARGE",
  "RPT_FILE_TYPE_UNSUPPORTED",
  "RPT_STORAGE_UNAVAILABLE",
  "RPT_FORBIDDEN",
  "RPT_NOT_FOUND",
])

export function getReportErrorKey(error) {
  if (REPORT_ERROR_CODES.includes(error?.code)) return `reportFlow.errors.${error.code}`
  return getApiErrorKey(error)
}

const UNCERTAIN_KINDS = new Set(["timeout", "network", "unknown"])

// 書き込み失敗の分類。どの分類でも自動で再送はしない。
// - cancelled: 送信前に取り消された(世代が変わった等)。何も表示しない
// - recheck: 送信後に取り消された。エラーは表示せず、再取得して結果を確かめる
// - conflict / attachmentConflict: 409。最新状態を再取得して利用者にやり直してもらう
// - uncertain: 送信後に応答がない・5xx。再取得して結果を確かめるまで操作させない
// - failed: 処理されなかったことが確かな失敗
export function classifyReportFailure(error) {
  if (error?.kind === "cancelled") return error.dispatched === true ? "recheck" : "cancelled"
  if (error?.status === 409) {
    return error.code === "RPT_ATTACHMENT_CONFLICT" ? "attachmentConflict" : "conflict"
  }
  if (error?.dispatched === true &&
    (error.status == null || error.status >= 500 || UNCERTAIN_KINDS.has(error.kind))) {
    return "uncertain"
  }
  return "failed"
}

const SUBMITTED_ASSIGNMENT = new Set(["IN_REVIEW", "APPROVED"])
const REVIEWED_REPORT = new Set(["APPROVED", "REJECTED"])
const sameVersion = (a, b) => a != null && b != null && String(a) === String(b)

// 提出結果が不明なときに、再取得した割当詳細で画面の扱いを決める。
// after が null なら再取得に失敗している
export function decideSubmitRecheck(before, after) {
  if (!after) return "unknown"
  if (SUBMITTED_ASSIGNMENT.has(after.status)) return "submitted"
  if (after.status === before?.status && sameVersion(after.version, before?.version)) return "notSubmitted"
  return "changed"
}

// 承認・却下の結果が不明なときに、再取得した報告詳細で画面の扱いを決める
export function decideReviewRecheck(before, after) {
  if (!after) return "unknown"
  if (REVIEWED_REPORT.has(after.status)) return "processed"
  if (after.status === "SUBMITTED" && sameVersion(after.version, before?.version)) return "notProcessed"
  return "changed"
}

// 連打や Enter の繰り返しで同じ操作が二重に始まらないよう、描画を待たずに同期的に塞ぐ
export function createActionGate() {
  let busy = false
  return {
    enter() {
      if (busy) return false
      busy = true
      return true
    },
    leave() {
      busy = false
    },
    get busy() {
      return busy
    },
  }
}
