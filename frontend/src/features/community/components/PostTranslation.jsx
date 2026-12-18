import { Languages } from "lucide-react"
import { useId, useState } from "react"
import { useTranslation } from "react-i18next"
import { Button } from "@/components/ui/button"
import { Card, CardContent } from "@/components/ui/card"
import { useTranslatePost } from "../hooks/useCommunityQueries"
import { getCommunityErrorKey } from "../lib/communityErrors"
import { currentTranslation } from "../lib/translationResult"

const targetLanguages = ["ko", "ja", "en"]

// COM-04 の翻訳。失敗しても原文はそのまま表示する
export function PostTranslation({ postId, sourceVersion }) {
  const { t, i18n } = useTranslation()
  const selectId = useId()
  const [language, setLanguage] = useState(i18n.resolvedLanguage === "ko" ? "ko" : "ja")
  const translate = useTranslatePost(postId)

  // 今見ている投稿・原文の version・選んだ言語と一致する翻訳だけを表示する
  const current = currentTranslation(translate.data, {
    idField: "postId",
    id: postId,
    sourceVersion,
    targetLanguage: language,
  })

  function changeLanguage(event) {
    setLanguage(event.target.value)
    translate.reset()
  }

  return (
    <div className="mt-4">
      <div className="flex flex-wrap items-center gap-2">
        <label htmlFor={selectId} className="text-sm">{t("community.translation.language")}</label>
        <select
          id={selectId}
          value={language}
          onChange={changeLanguage}
          className="h-9 rounded-md border border-input bg-card px-2 text-sm max-md:h-11"
        >
          {targetLanguages.map(code => (
            <option key={code} value={code}>{t(`community.translation.languages.${code}`)}</option>
          ))}
        </select>
        <Button variant="outline" onClick={() => translate.mutate(language)} disabled={translate.isPending}>
          <Languages aria-hidden="true" />
          {translate.isPending ? t("community.translation.translating") : t("community.translation.translate")}
        </Button>
      </div>

      {translate.isError && (
        <p role="alert" className="mt-2 text-sm text-destructive">
          {t("community.translation.failed")} {t(getCommunityErrorKey(translate.error))}
        </p>
      )}

      {current && (
        <Card className="mt-3 border-primary/40">
          <CardContent className="max-sm:px-4">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <span className="rounded bg-muted px-2 py-0.5 text-xs">{t("community.translation.machine")}</span>
              <Button variant="ghost" size="sm" onClick={() => translate.reset()}>
                {t("community.translation.showOriginal")}
              </Button>
            </div>
            <p className="mt-2 font-semibold wrap-anywhere">{current.translatedTitle}</p>
            <p className="mt-2 whitespace-pre-wrap wrap-anywhere">{current.translatedContent}</p>
          </CardContent>
        </Card>
      )}
    </div>
  )
}