import { getReportErrorKey } from "./reportMutationOutcome.js"

// 業務報告の翻訳（TRN-API-03）で選べる言語
export const REPORT_TRANSLATION_LANGUAGES = Object.freeze(["ko", "ja", "en"])

// 翻訳のエラーコード → reportFlow.translation の文言。ここにないコードは報告・共通の対応表に任せる
const TRANSLATION_ERROR_KEYS = Object.freeze({
  TRN_LANGUAGE_UNSUPPORTED: "reportFlow.translation.errors.TRN_LANGUAGE_UNSUPPORTED",
  TRN_RATE_LIMITED: "reportFlow.translation.errors.TRN_RATE_LIMITED",
  TRN_PROVIDER_UNAVAILABLE: "reportFlow.translation.errors.TRN_PROVIDER_UNAVAILABLE",
  // 呼び出し回数を確認できないとき（Redis の障害）。利用者には翻訳サービスを使えない案内を出す
  TRN_RATE_LIMIT_UNAVAILABLE: "reportFlow.translation.errors.TRN_PROVIDER_UNAVAILABLE",
})

export function getReportTranslationErrorKey(error) {
  if (Object.hasOwn(TRANSLATION_ERROR_KEYS, error?.code)) return TRANSLATION_ERROR_KEYS[error.code]
  return getReportErrorKey(error)
}

// 画面の言語が韓国語なら韓国語、それ以外は日本語を最初に選ぶ
export function initialTranslationLanguage(uiLanguage) {
  return uiLanguage === "ko" ? "ko" : "ja"
}

const sameValue = (a, b) => a != null && b != null && String(a) === String(b)

// 翻訳の応答が、今見ている報告・原文の version・選んだ言語とすべて一致するときだけ返す。
// 承認・却下などで version が変わった報告や、別の言語の応答は古い翻訳なので表示しない
export function currentReportTranslation(result, { reportId, sourceVersion, targetLanguage }) {
  if (!result) return null
  if (!sameValue(result.reportId, reportId)) return null
  if (!sameValue(result.sourceVersion, sourceVersion)) return null
  if (result.targetLanguage !== targetLanguage) return null
  if (typeof result.translatedMemo !== "string") return null
  return result
}

// 翻訳の応答が、画面に表示している報告より新しい version の原文を翻訳したものか。
// 画面を開いている間に別の利用者が承認・却下した場合で、利用者に最新の報告を読み込むよう案内する
export function hasNewerReportSource(result, { reportId, sourceVersion, targetLanguage }) {
  if (!result) return false
  if (!sameValue(result.reportId, reportId)) return false
  if (result.targetLanguage !== targetLanguage) return false
  if (result.sourceVersion == null || sourceVersion == null) return false
  const translated = Number(result.sourceVersion)
  const shown = Number(sourceVersion)
  if (!Number.isSafeInteger(translated) || !Number.isSafeInteger(shown)) return false
  return translated > shown
}