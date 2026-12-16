import { Languages } from "lucide-react"
import { useId, useState } from "react"
import { useTranslation } from "react-i18next"
import { Button } from "@/components/ui/button"
import { Card, CardContent } from "@/components/ui/card"
import { useTranslatePost } from "../hooks/useCommunityQueries"
import { getCommunityErrorKey } from "../lib/communityErrors"

const targetLanguages = ["ko", "ja", "en"]

// COM-04 の翻訳。失敗しても原文はそのまま表示する
export function PostTranslation({ postId }) {
  const { t, i18n } = useTranslation()
  const selectId = useId()
  const [language, setLanguage] = useState(i18n.resolvedLanguage === "ko" ? "ko" : "ja")
  const translate = useTranslatePost(postId)

  return (
    <div className="mt-4">
      <div className="flex flex-wrap items-center gap-2">
        <label htmlFor={selectId} className="text-sm">{t("community.translation.language")}</label>
        <select
          id={selectId}
          value={language}
          onChange={event => setLanguage(event.target.value)}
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

      {translate.data && (
        <Card className="mt-3 border-primary/40">
          <CardContent className="max-sm:px-4">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <span className="rounded bg-muted px-2 py-0.5 text-xs">{t("community.translation.machine")}</span>
              <Button variant="ghost" size="sm" onClick={() => translate.reset()}>
                {t("community.translation.showOriginal")}
              </Button>
            </div>
            <p className="mt-2 font-semibold wrap-anywhere">{translate.data.translatedTitle}</p>
            <p className="mt-2 whitespace-pre-wrap wrap-anywhere">{translate.data.translatedContent}</p>
          </CardContent>
        </Card>
      )}
    </div>
  )
}