import { Languages } from "lucide-react"
import { useId, useState } from "react"
import { useTranslation } from "react-i18next"
import { Button } from "@/components/ui/button"
import { useTranslateComment } from "../hooks/useCommunityQueries"
import { getCommunityErrorKey } from "../lib/communityErrors"
import { currentTranslation } from "../lib/translationResult"

const targetLanguages = ["ko", "ja", "en"]

// コメントの翻訳。失敗してもコメントの原文はそのまま表示する
export function CommentTranslation({ commentId, sourceVersion }) {
  const { t, i18n } = useTranslation()
  const selectId = useId()
  const [language, setLanguage] = useState(i18n.resolvedLanguage === "ko" ? "ko" : "ja")
  const translate = useTranslateComment(commentId)

  // 今見ているコメント・原文の version・選んだ言語と一致する翻訳だけを表示する
  const current = currentTranslation(translate.data, {
    idField: "commentId",
    id: commentId,
    sourceVersion,
    targetLanguage: language,
  })

  function changeLanguage(event) {
    setLanguage(event.target.value)
    translate.reset()
  }

  return (
    <div className="mt-2">
      <div className="flex flex-wrap items-center gap-2">
        <label htmlFor={selectId} className="sr-only">{t("community.translation.language")}</label>
        <select
          id={selectId}
          value={language}
          onChange={changeLanguage}
          className="h-8 rounded-md border border-input bg-card px-2 text-xs max-md:h-11"
        >
          {targetLanguages.map(code => (
            <option key={code} value={code}>{t(`community.translation.languages.${code}`)}</option>
          ))}
        </select>
        <Button
          variant="ghost"
          size="sm"
          onClick={() => translate.mutate(language)}
          disabled={translate.isPending}
        >
          <Languages aria-hidden="true" />
          {translate.isPending ? t("community.translation.translating") : t("community.translation.translate")}
        </Button>
      </div>

      {translate.isError && (
        <p role="alert" className="mt-1 text-xs text-destructive">
          {t("community.translation.failed")} {t(getCommunityErrorKey(translate.error))}
        </p>
      )}

      {current && (
        <div className="mt-2 rounded-md border border-primary/40 p-3">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <span className="rounded bg-muted px-2 py-0.5 text-xs">{t("community.translation.machine")}</span>
            <Button variant="ghost" size="sm" onClick={() => translate.reset()}>
              {t("community.translation.showOriginal")}
            </Button>
          </div>
          <p className="mt-1 whitespace-pre-wrap wrap-anywhere text-sm">{current.translatedContent}</p>
        </div>
      )}
    </div>
  )
}