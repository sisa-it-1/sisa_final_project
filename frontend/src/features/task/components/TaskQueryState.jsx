import { useTranslation } from "react-i18next"
import { ErrorState } from "@/components/common/ErrorState"
import { LoadingState } from "@/components/common/LoadingState"
import { canRetryTaskRead, getTaskErrorKey } from "../lib/taskErrors.js"

export function TaskQueryState({ query, pageMismatch = false }) {
  const { t } = useTranslation()
  if (query.isPending || query.isFetching) return <LoadingState />
  if (!query.isError && !pageMismatch) return null
  const retry = pageMismatch || canRetryTaskRead(query.error)
  return <ErrorState message={t(pageMismatch ? "task.errors.pageMismatch" : getTaskErrorKey(query.error))}
    onRetry={retry ? () => query.refetch({ cancelRefetch: false }) : undefined}
    retrying={query.isFetching} />
}
