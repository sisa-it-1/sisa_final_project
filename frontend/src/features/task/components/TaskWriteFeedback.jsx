import { useTranslation } from "react-i18next"
import { getTaskErrorKey } from "../lib/taskErrors.js"
import { isTaskAccessDenied } from "../lib/taskWriteFlow.js"

export function TaskWriteFeedback({ state, query, onReload }) {
  const { t } = useTranslation()
  const errorKey = state.phase === "ready" && query.isError ? getTaskErrorKey(query.error) : state.errorKey
  const busy = state.phase === "writing" || state.phase === "reloading"
  const needsReload = state.phase === "reloadRequired" || query.isError
  const reason = state.phase === "ready" && query.isError
    ? (isTaskAccessDenied(query.error) ? "denied" : "manual")
    : state.reason
  return (
    <div className="space-y-2">
      {state.phase === "writing" && <p role="status">{t("task.write.writing")}</p>}
      {state.phase === "reloading" && <p role="status">{t("task.write.reloading")}</p>}
      {!busy && reason && (
        <p role={["saved", "reloaded"].includes(reason) ? "status" : "alert"}
          className={["saved", "reloaded"].includes(reason) ? "text-sm" : "text-sm text-destructive"}>
          {t(`task.write.${reason}`)}
        </p>
      )}
      {!busy && errorKey && <p role="alert" className="text-sm text-destructive">{t(errorKey)}</p>}
      {state.reloadFailed && <p role="alert" className="text-sm text-destructive">{t("task.write.reloadFailed")}</p>}
      {needsReload && (
        <button type="button" disabled={busy || query.isFetching}
          className="rounded-md border px-4 py-2 disabled:opacity-50"
          onClick={onReload}>
          {t("task.write.reload")}
        </button>
      )}
    </div>
  )
}
