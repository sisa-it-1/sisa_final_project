import { Languages } from "lucide-react"
import { useId, useState } from "react"
import { useMutation } from "@tanstack/react-query"
import { useTranslation } from "react-i18next"
import { Button } from "@/components/ui/button"
import { translateReport } from "../api/reportApi"
import {
  REPORT_TRANSLATION_LANGUAGES,
  currentReportTranslation,
  getReportTranslationErrorKey,
  initialTranslationLanguage,
} from "../lib/reportTranslation"

// 報告のメモと却下理由の翻訳（TRN-API-03）。失敗しても原文はそのまま表示する。
// 会社が変わると親コンポーネントが作り直されるので、前の会社の翻訳は残らない
export default function ReportTranslation({ scope, report }) {
  const { t, i18n } = useTranslation()
  const selectId = useId()
  const [language, setLanguage] = useState(() =>
    initialTranslationLanguage(i18n.resolvedLanguage)
  )

  const translate = useMutation({
    mutationFn: targetLanguage => translateReport(report.id, targetLanguage),
    retry: false,
  })

  // 今見ている報告・原文の version・選んだ言語と一致する翻訳だけを表示する
  const current = currentReportTranslation(translate.data, {
    reportId: report.id,
    sourceVersion: report.version,
    targetLanguage: language,
  })

  function changeLanguage(event) {
    setLanguage(event.target.value)
    translate.reset()
  }

  function handleTranslate() {
    if (!scope.ready || translate.isPending) return
    translate.mutate(language)
  }

  return (
    <div className="space-y-3">
      <div className="flex flex-wrap items-center gap-2">
        <label htmlFor={selectId} className="text-sm">
          {t("reportFlow.translation.language")}
        </label>
        <select
          id={selectId}
          value={language}
          onChange={changeLanguage}
          className="h-9 rounded-md border border-input bg-card px-2 text-sm max-md:h-11"
        >
          {REPORT_TRANSLATION_LANGUAGES.map(code => (
            <option key={code} value={code}>
              {t(`reportFlow.translation.languages.${code}`)}
            </option>
          ))}
        </select>
        <Button
          type="button"
          variant="outline"
          onClick={handleTranslate}
          disabled={!scope.ready || translate.isPending}
        >
          <Languages aria-hidden="true" />
          {translate.isPending
            ? t("reportFlow.translation.translating")
            : t("reportFlow.translation.translate")}
        </Button>
      </div>

      {translate.isError && (
        <p role="alert" className="text-sm text-destructive">
          {t("reportFlow.translation.failed")}{" "}
          {t(getReportTranslationErrorKey(translate.error))}
        </p>
      )}

      {current && (
        <div className="space-y-3 rounded-md border border-primary/40 p-3">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <span className="rounded bg-muted px-2 py-0.5 text-xs">
              {t("reportFlow.translation.machine")}
            </span>
            <Button
              type="button"
              variant="ghost"
              size="sm"
              onClick={() => translate.reset()}
            >
              {t("reportFlow.translation.showOriginal")}
            </Button>
          </div>

          <div>
            <p className="text-sm font-semibold">
              {t("reportFlow.translation.memo")}
            </p>
            <p className="whitespace-pre-wrap break-words">
              {current.translatedMemo}
            </p>
          </div>

          {current.translatedRejectionReason && (
            <div>
              <p className="text-sm font-semibold text-destructive">
                {t("reportFlow.translation.rejectionReason")}
              </p>
              <p className="whitespace-pre-wrap break-words">
                {current.translatedRejectionReason}
              </p>
            </div>
          )}
        </div>
      )}
    </div>
  )
}