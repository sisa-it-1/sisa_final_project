import { Eye, Languages, LoaderCircle, RotateCcw } from "lucide-react"
import { useId, useReducer } from "react"
import { useTranslation } from "react-i18next"
import { Button } from "@/components/ui/button"
import { cn } from "@/lib/utils"
import { isSameContext } from "../lib/communityContext"
import { getCommunityErrorKey } from "../lib/communityErrors"
import { currentTranslation } from "../lib/translationResult"
import {
  TRANSLATION_LANGUAGES,
  canRetryTranslation,
  hasNewerSource,
  initialTranslationView,
  shownTranslation,
  targetLanguageOf,
  translateAction,
  translationViewReducer,
} from "../lib/translationView"

// 投稿・コメントの本文と翻訳の操作。原文と翻訳文を同じ場所で切り替えて表示する
// - 最初は原文を表示し、翻訳先は画面の言語（自分で選んだらその言語）
// - 翻訳済みの言語は、もう一度表示しても API を呼ばない
// - 翻訳に失敗しても原文はそのまま表示する
// translate は useTranslatePost / useTranslateComment の戻り値
// target は { idField, id, sourceVersion }。今見ている対象と原文の version
export function TranslatableContent({ translate, target, compact = false, original, renderTranslation }) {
  const { t, i18n } = useTranslation()
  const selectId = useId()
  const [state, dispatch] = useReducer(translationViewReducer, translate.context, initialTranslationView)
  const sameContext = isSameContext(state.context, translate.context)
  const targetLanguage = targetLanguageOf(state, i18n.resolvedLanguage)

  // 会社・利用者が変わったら、前の会社の翻訳を忘れる（前回の描画の値と比べる React の書き方）
  // 翻訳が届いたら、今の対象・原文の version・要求した言語と一致するものだけを受け取る
  const requested = translate.variables?.targetLanguage
  const arrived = sameContext && requested
    ? currentTranslation(translate.data, { ...target, targetLanguage: requested })
    : null
  if (!sameContext) {
    dispatch({ type: "context", context: translate.context })
  } else if (arrived && state.results[requested] !== arrived) {
    dispatch({ type: "succeeded", context: translate.context, target, language: requested, result: arrived })
  }

  const view = sameContext ? state : initialTranslationView(translate.context)
  const shown = shownTranslation(view)
  const action = translateAction(view, targetLanguage, { pending: translate.isPending })
  const sourceUpdated = hasNewerSource(translate.data, target)
  const error = translate.isError ? translate.error : null

  function changeLanguage(event) {
    dispatch({ type: "select", language: event.target.value })
    // 前の言語のエラーは消す。翻訳済みの結果はこの画面に残っているので消えない
    if (translate.isError) translate.reset()
  }

  function runAction() {
    if (action === "showTranslation") dispatch({ type: "showTranslation", language: targetLanguage })
    else if (action === "translate") translate.mutate(targetLanguage)
  }

  const languageName = code => t(`community.translation.languages.${code}`)
  const buttonSize = compact ? "sm" : "default"

  return (
    <div className={compact ? "mt-1" : ""}>
      {shown ? (
        <div lang={view.shown} className={cn("rounded-md border border-primary/40", compact ? "p-3" : "")}>
          <p className={cn(compact ? "" : "px-6 pt-4 max-sm:px-4")}>
            <span className="rounded bg-muted px-2 py-0.5 text-xs">
              {t("community.translation.machineLanguage", { language: languageName(view.shown) })}
            </span>
          </p>
          {renderTranslation(shown)}
        </div>
      ) : (
        original
      )}

      <div className={cn("flex flex-wrap items-center gap-2", compact ? "mt-2" : "mt-4")}>
        <label htmlFor={selectId} className={compact ? "sr-only" : "text-sm"}>
          {t("community.translation.language")}
        </label>
        <select
          id={selectId}
          value={targetLanguage}
          onChange={changeLanguage}
          disabled={translate.busy}
          className={cn(
            "rounded-md border border-input bg-card px-2 max-md:h-11",
            compact ? "h-8 text-xs" : "h-9 text-sm",
          )}
        >
          {TRANSLATION_LANGUAGES.map(code => (
            <option key={code} value={code}>{languageName(code)}</option>
          ))}
        </select>

        {action && (
          <Button
            type="button"
            variant={compact ? "ghost" : "outline"}
            size={buttonSize}
            onClick={runAction}
            disabled={action === "translating" || translate.busy}
            aria-busy={action === "translating"}
          >
            {action === "translating"
              ? <LoaderCircle aria-hidden="true" className="animate-spin" />
              : action === "showTranslation" ? <Eye aria-hidden="true" /> : <Languages aria-hidden="true" />}
            {t(`community.translation.actions.${action}`)}
          </Button>
        )}

        {shown && (
          <Button type="button" variant="ghost" size={buttonSize} onClick={() => dispatch({ type: "showOriginal" })}>
            {t("community.translation.showOriginal")}
          </Button>
        )}
      </div>

      <div aria-live="polite" className={compact ? "text-xs" : "text-sm"}>
        {action === "translating" && (
          <p className="mt-2 text-muted-foreground">{t("community.translation.translatingNotice")}</p>
        )}
        {sourceUpdated && (
          <p className="mt-2 text-muted-foreground">{t("community.translation.sourceUpdated")}</p>
        )}
      </div>

      {error && (
        <div role="alert" className={cn("mt-2 flex flex-wrap items-center gap-2 text-destructive", compact ? "text-xs" : "text-sm")}>
          <p>
            {t("community.translation.failed")} {t(getCommunityErrorKey(error))}
          </p>
          {canRetryTranslation(error) && (
            <Button
              type="button"
              variant="outline"
              size="sm"
              onClick={() => translate.mutate(targetLanguage)}
              disabled={translate.busy}
            >
              <RotateCcw aria-hidden="true" />
              {t("community.translation.retry")}
            </Button>
          )}
        </div>
      )}
    </div>
  )
}
