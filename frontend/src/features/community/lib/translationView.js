import { isSameContext } from "./communityContext.js"
import { currentTranslation } from "./translationResult.js"

// 掲示板の翻訳（TRN-API-01/02）で選べる言語。バックエンドの Language enum（ja / ko / en）と同じ
export const TRANSLATION_LANGUAGES = Object.freeze(["ko", "ja", "en"])

// 画面の言語（i18next の言語コード）を翻訳先の言語に直す。ko-KR のような地域付きのコードも受け付ける。
// 画面は日本語と韓国語だけなので、それ以外は既定の日本語にする
export function uiTranslationLanguage(uiLanguage) {
  const base = typeof uiLanguage === "string" ? uiLanguage.toLowerCase().split(/[-_]/)[0] : ""
  return base === "ko" ? "ko" : "ja"
}

// 翻訳の表示状態。会社・利用者（context）ごとに作り直す
// - selected: 利用者が自分で選んだ翻訳先。選んでいなければ null で、画面の言語に合わせる
// - shown: 翻訳文を表示している言語。原文を表示しているときは null
// - results: この画面で成功した翻訳（言語ごと）。保存はせず、画面を閉じれば消える
export function initialTranslationView(context) {
  return { context, selected: null, shown: null, results: {} }
}

// 翻訳先の言語。自分で選んだ言語を優先し、選んでいなければ画面の言語を使う
export function targetLanguageOf(state, uiLanguage) {
  return state.selected ?? uiTranslationLanguage(uiLanguage)
}

// 翻訳文を表示しているときの翻訳結果。表示中の言語の結果がなければ原文を表示する
export function shownTranslation(state) {
  if (state.shown === null) return null
  return state.results[state.shown] ?? null
}

// 翻訳の表示状態を変える純粋関数。翻訳 API は呼ばない
// target は { idField, id, sourceVersion }。今見ている投稿・コメントと原文の version
export function translationViewReducer(state, action) {
  switch (action.type) {
    // 会社・利用者が変わったら、前の会社の翻訳と選択をすべて忘れる
    case "context":
      return isSameContext(state.context, action.context) ? state : initialTranslationView(action.context)
    case "select":
      if (!TRANSLATION_LANGUAGES.includes(action.language)) return state
      return state.selected === action.language ? state : { ...state, selected: action.language }
    // 翻訳に成功した。今の会社・対象・原文の version・要求した言語と一致する結果だけを受け取り、翻訳文を表示する
    case "succeeded": {
      if (!isSameContext(state.context, action.context)) return state
      const result = currentTranslation(action.result, { ...action.target, targetLanguage: action.language })
      if (!result || state.results[action.language] === result) return state
      return { ...state, shown: action.language, results: { ...state.results, [action.language]: result } }
    }
    // 翻訳済みの言語の翻訳文をもう一度表示する。結果がなければ何もしない（ここでは API を呼ばない）
    case "showTranslation":
      return Object.hasOwn(state.results, action.language) ? { ...state, shown: action.language } : state
    case "showOriginal":
      return state.shown === null ? state : { ...state, shown: null }
    default:
      return state
  }
}

// 翻訳ボタンの動き
// - "translating": 翻訳中（押せない）
// - "showTranslation": 選んだ言語の翻訳がこの画面にあるので、API を呼ばずに表示する
// - "translate": 翻訳 API を呼ぶ
// - null: 選んだ言語の翻訳文を表示中なので、翻訳ボタンは出さない（「原文を表示」だけを出す）
export function translateAction(state, targetLanguage, { pending = false } = {}) {
  if (pending) return "translating"
  if (state.shown === targetLanguage && Object.hasOwn(state.results, targetLanguage)) return null
  if (Object.hasOwn(state.results, targetLanguage)) return "showTranslation"
  return "translate"
}

// もう一度押しても結果が変わらないエラーには、再試行ボタンを出さない。
// 429（回数の上限）は利用者が時間をおいて手動で再試行できるようにする（自動では再試行しない）
const FINAL_CODES = new Set(["COM_NOT_FOUND", "COM_FORBIDDEN", "TRN_LANGUAGE_UNSUPPORTED"])
const FINAL_KINDS = new Set(["authentication", "forbidden", "validation", "cancelled"])

export function canRetryTranslation(error) {
  if (!error) return false
  if (FINAL_CODES.has(error.code)) return false
  if (FINAL_KINDS.has(error.kind)) return false
  if (error.status === 404) return false
  return true
}

const sameValue = (a, b) => a != null && b != null && String(a) === String(b)

// 翻訳の応答が、画面に表示している原文より新しい version を翻訳したものか。
// 翻訳中に投稿・コメントが更新された場合で、翻訳文は出さずに最新の内容の読み込みを案内する
export function hasNewerSource(result, { idField, id, sourceVersion }) {
  if (!result || !sameValue(result[idField], id)) return false
  const translated = Number(result.sourceVersion)
  const shown = Number(sourceVersion)
  if (!Number.isSafeInteger(translated) || !Number.isSafeInteger(shown)) return false
  return translated > shown
}

// 翻訳の要求を同時に1件だけにする門。応答（成功・失敗）が届いたら leave で開ける
// 翻訳の回数は利用者ごとに制限されているため、連続クリックで要求を重ねない
export function createTranslationGate() {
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
