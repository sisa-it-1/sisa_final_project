import { Languages } from "lucide-react"
import { useId, useState } from "react"
import { useMutation } from "@tanstack/react-query"
import { useTranslation } from "react-i18next"
import { Button } from "@/components/ui/button"
import { taskApi } from "../api/taskApi.js"
import { taskQueryScope } from "../lib/taskQueryScope.js"
import {
  TASK_TRANSLATION_LANGUAGES,
  currentTaskTranslation,
  getTaskTranslationErrorKey,
  hasNewerTaskSource,
  initialTranslationLanguage,
  requestTaskTranslation,
  taskTranslationSource,
} from "../lib/taskTranslation.js"
import { createActionGate } from "../../reports/lib/reportMutationOutcome.js"

// 業務指示のタイトル・本文の翻訳（TRN-API-04/05）。失敗しても原文はそのまま表示する。
// 会社・業務・割当が変わると詳細画面ごと作り直されるので、前の翻訳は残らない
export default function TaskTranslation({ kind, context, detail, onReload, reloading }) {
  const { t, i18n } = useTranslation()
  const selectId = useId()
  const scope = taskQueryScope(context)
  const [language, setLanguage] = useState(() =>
    initialTranslationLanguage(i18n.resolvedLanguage)
  )
  // 連続クリックでも翻訳の要求は1件だけ。翻訳の回数は掲示板・業務報告と共有しているため
  const [gate] = useState(() => createActionGate())

  const translate = useMutation({
    mutationFn: ({ tenantId, id, targetLanguage }) =>
      requestTaskTranslation(taskApi, { kind, tenantId, id, targetLanguage }),
    retry: false,
    // 表示をリセットしても必ず呼ばれるよう、mutate ごとではなくここで解除する
    onSettled: () => gate.leave(),
  })

  // 今見ている会社・業務（割当）・原文の version・選んだ言語と一致する翻訳だけを表示する
  const shown = {
    tenantId: scope.tenantId,
    ...taskTranslationSource(kind, detail),
    targetLanguage: language,
  }
  const current = currentTaskTranslation(translate.data, shown)

  // 翻訳中に業務が更新された場合は、翻訳を出さずに最新の業務の読み込みを案内する。
  // 自動で再読み込み・再翻訳はしない
  const sourceUpdated = hasNewerTaskSource(translate.data, shown)

  function changeLanguage(event) {
    // 翻訳中は言語を変えられない（前の要求は取り消せないため、重複して翻訳しない）
    if (gate.busy) return
    setLanguage(event.target.value)
    translate.reset()
  }

  function handleTranslate() {
    if (!scope.ready || !gate.enter()) return
    translate.mutate({ tenantId: scope.tenantId, id: detail.id, targetLanguage: language })
  }

  return (
    <section className="mx-6 space-y-3 rounded-lg border p-4">
      <div className="flex flex-wrap items-center gap-2">
        <label htmlFor={selectId} className="text-sm">
          {t("task.translation.language")}
        </label>
        <select
          id={selectId}
          value={language}
          onChange={changeLanguage}
          disabled={translate.isPending}
          className="h-9 rounded-md border border-input bg-card px-2 text-sm max-md:h-11"
        >
          {TASK_TRANSLATION_LANGUAGES.map(code => (
            <option key={code} value={code}>
              {t(`task.translation.languages.${code}`)}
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
            ? t("task.translation.translating")
            : t("task.translation.translate")}
        </Button>
      </div>

      {translate.isError && (
        <p role="alert" className="text-sm text-destructive">
          {t("task.translation.failed")}{" "}
          {t(getTaskTranslationErrorKey(translate.error))}
        </p>
      )}

      {sourceUpdated && (
        <div role="status" className="space-y-2 text-sm text-muted-foreground">
          <p>{t("task.translation.sourceUpdated")}</p>
          <Button
            type="button"
            variant="outline"
            disabled={reloading}
            onClick={onReload}
          >
            {t("task.translation.reload")}
          </Button>
        </div>
      )}

      {current && (
        <div className="space-y-3 rounded-md border border-primary/40 p-3">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <span className="rounded bg-muted px-2 py-0.5 text-xs">
              {t("task.translation.machine")}
            </span>
            <Button
              type="button"
              variant="ghost"
              size="sm"
              onClick={() => translate.reset()}
            >
              {t("task.translation.showOriginal")}
            </Button>
          </div>

          <div>
            <p className="text-sm font-semibold">{t("task.translation.title")}</p>
            <p className="whitespace-pre-wrap break-words">{current.translatedTitle}</p>
          </div>

          {current.translatedContent != null && (
            <div>
              <p className="text-sm font-semibold">{t("task.translation.content")}</p>
              <p className="whitespace-pre-wrap break-words">{current.translatedContent}</p>
            </div>
          )}
        </div>
      )}
    </section>
  )
}
