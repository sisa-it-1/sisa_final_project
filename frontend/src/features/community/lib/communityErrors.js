import { getApiErrorKey } from "@/api/errorMessages"
import { setServerErrors } from "@/lib/formErrors"

// コミュニティと翻訳のエラーコード → 表示する文言のキー（共通にないものだけ）
const codeKeys = {
  COM_NOT_FOUND: "community.errors.notFound",
  COM_FORBIDDEN: "community.errors.forbidden",
  COM_STATE_CONFLICT: "community.errors.conflict",
  TRN_LANGUAGE_UNSUPPORTED: "community.errors.languageUnsupported",
  TRN_RATE_LIMITED: "community.errors.translationLimited",
  TRN_PROVIDER_UNAVAILABLE: "community.errors.translationUnavailable",
  // 呼び出し回数を確認できないとき（Redis の障害）。利用者には翻訳サービスを使えない案内を出す
  TRN_RATE_LIMIT_UNAVAILABLE: "community.errors.translationUnavailable",
}

export function getCommunityErrorKey(error) {
  if (Object.hasOwn(codeKeys, error?.code)) return codeKeys[error.code]
  return getApiErrorKey(error)
}

// フォーム用。入力項目のエラーは共通の setServerErrors に任せ、それ以外はコミュニティの文言で表示する
export function setCommunityServerErrors(error, setError, fieldMap, t) {
  if (error?.kind === "validation" || !Object.hasOwn(codeKeys, error?.code)) {
    setServerErrors(error, setError, fieldMap, t)
    return
  }
  setError("root.server", { type: "server", message: t(codeKeys[error.code]) })
}