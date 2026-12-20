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
  hasNewerReportSource,
  initialTranslationLanguage,
} from "../lib/reportTranslation"
import { createActionGate } from "../lib/reportMutationOutcome"

// 報告のメモと却下理由の翻訳（TRN-API-03）。失敗しても原文はそのまま表示する。
// 会社が変わると親コンポーネントが作り直されるので、前の会社の翻訳は残らない
export default function ReportTranslation({ scope, report, onReload, reloading }) {
  const { t, i18n } = useTranslation()
  const selectId = useId()
  const [language, setLanguage] = useState(() =>
    initialTranslationLanguage(i18n.resolvedLanguage)
  )
  // 連続クリックでも翻訳の要求は1件だけ。翻訳の回数は掲示板・コメントと共有しているため
  const [gate] = useState(() => createActionGate())

  const translate = useMutation({
    mutationFn: targetLanguage => translateReport(report.id, targetLanguage),
    retry: false,
    // 表示をリセットしても必ず呼ばれるよう、mutate ごとではなくここで解除する
    onSettled: () => gate.leave(),
  })

  // 今見ている報告・原文の version・選んだ言語と一致する翻訳だけを表示する
  const shown = {
    reportId: report.id,
    sourceVersion: report.version,
    targetLanguage: language,
  }
  const current = currentReportTranslation(translate.data, shown)

  // 翻訳中に別の利用者が承認・却下した場合は、翻訳を出さずに最新の報告の読み込みを案内する。
  // 自動で再読み込み・再翻訳はしない
  const sourceUpdated = hasNewerReportSource(translate.data, shown)

  function changeLanguage(event) {
    // 翻訳中は言語を変えられない（前の要求は取り消せないため、重複して翻訳しない）
    if (gate.busy) return
    setLanguage(event.target.value)
    translate.reset()
  }

  function handleTranslate() {
    if (!scope.ready || !gate.enter()) return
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
          disabled={translate.isPending}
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

      {sourceUpdated && (
        <div role="status" className="space-y-2 text-sm text-muted-foreground">
          <p>{t("reportFlow.translation.sourceUpdated")}</p>
          <Button
            type="button"
            variant="outline"
            disabled={reloading}
            onClick={onReload}
          >
            {t("reportFlow.reload")}
          </Button>
        </div>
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