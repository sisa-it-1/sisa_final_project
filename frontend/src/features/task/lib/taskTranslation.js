import { TASK_TRANSLATION_LANGUAGES } from "./taskApiContract.js"
import { getTaskErrorKey } from "./taskErrors.js"

export { TASK_TRANSLATION_LANGUAGES }
// 最初の言語の選び方は業務報告の翻訳と同じ（画面が韓国語なら韓国語、それ以外は日本語）
export { initialTranslationLanguage } from "../../reports/lib/reportTranslation.js"

// 翻訳のエラーコード → task.translation の文言。ここにないコードは業務の共通の対応表に任せる
const TRANSLATION_ERROR_KEYS = Object.freeze({
  TRN_LANGUAGE_UNSUPPORTED: "task.translation.errors.TRN_LANGUAGE_UNSUPPORTED",
  TRN_RATE_LIMITED: "task.translation.errors.TRN_RATE_LIMITED",
  TRN_PROVIDER_UNAVAILABLE: "task.translation.errors.TRN_PROVIDER_UNAVAILABLE",
  // 呼び出し回数を確認できないとき（Redis の障害）。利用者には翻訳サービスを使えない案内を出す
  TRN_RATE_LIMIT_UNAVAILABLE: "task.translation.errors.TRN_PROVIDER_UNAVAILABLE",
})

export function getTaskTranslationErrorKey(error) {
  if (Object.hasOwn(TRANSLATION_ERROR_KEYS, error?.code)) return TRANSLATION_ERROR_KEYS[error.code]
  return getTaskErrorKey(error)
}

// 画面に表示している原文の識別情報。
// 割当の version は割当そのものの version なので使わず、業務（タイトル・本文）の taskVersion を使う
export function taskTranslationSource(kind, detail) {
  if (kind === "assignment") {
    return { taskId: detail?.taskId, assignmentId: detail?.id, sourceVersion: detail?.taskVersion }
  }
  return { taskId: detail?.id, assignmentId: null, sourceVersion: detail?.version }
}

// 翻訳を要求する。会社（tenantId）は応答に含まれないため、要求に使った会社を結果に記録して画面の会社と照合する
export async function requestTaskTranslation(api, { kind, tenantId, id, targetLanguage, signal }) {
  const result = kind === "assignment"
    ? await api.translateAssignment(tenantId, id, targetLanguage, signal)
    : await api.translateTask(tenantId, id, targetLanguage, signal)
  return { ...result, tenantId: String(tenantId) }
}

const sameValue = (a, b) => a != null && b != null && String(a) === String(b)

// 会社・業務・割当・選んだ言語が今の画面と同じ要求の応答か
function sameContext(result, shown) {
  if (!result) return false
  if (!sameValue(result.tenantId, shown.tenantId)) return false
  if (!sameValue(result.taskId, shown.taskId)) return false
  if (shown.assignmentId == null) {
    if (result.assignmentId != null) return false
  } else if (!sameValue(result.assignmentId, shown.assignmentId)) {
    return false
  }
  return result.targetLanguage === shown.targetLanguage
}

// 会社・業務・割当・原文の version・言語がすべて一致するときだけ翻訳を返す
export function currentTaskTranslation(result, shown) {
  if (!sameContext(result, shown)) return null
  if (!sameValue(result.sourceVersion, shown.sourceVersion)) return null
  if (typeof result.translatedTitle !== "string") return null
  return result
}

// 翻訳した原文が、画面に表示している業務より新しい version か。
// 画面を開いている間に業務が更新された場合で、最新の業務を読み込むよう案内する（自動で再翻訳しない）
export function hasNewerTaskSource(result, shown) {
  if (!sameContext(result, shown)) return false
  if (result.sourceVersion == null || shown.sourceVersion == null) return false
  const translated = Number(result.sourceVersion)
  const current = Number(shown.sourceVersion)
  if (!Number.isSafeInteger(translated) || !Number.isSafeInteger(current)) return false
  return translated > current
}
