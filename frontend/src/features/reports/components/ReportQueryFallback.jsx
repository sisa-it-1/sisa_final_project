import { useTranslation } from "react-i18next"
import { Button } from "@/components/ui/button"
import { ErrorState } from "@/components/common/ErrorState"
import { getReportErrorKey } from "../lib/reportMutationOutcome"

// 조회 실패 표시. 세대가 바뀌어 취소된 응답(cancelled)은 오류로 보여 주지 않고,
// 오류 문구 없이 다시 불러오기 버튼만 표시한다
export default function ReportQueryFallback({ query, retry = true }) {
  const { t } = useTranslation()

  if (query.error?.kind === "cancelled") {
    return (
      <div role="status" className="space-y-2 text-sm text-muted-foreground">
        <p>{t("reportFlow.reloadNotice")}</p>
        <Button
          type="button"
          variant="outline"
          disabled={query.isFetching}
          onClick={() => query.refetch({ cancelRefetch: false })}
        >
          {t("reportFlow.reload")}
        </Button>
      </div>
    )
  }

  return (
    <ErrorState
      message={t(getReportErrorKey(query.error))}
      onRetry={retry ? () => query.refetch({ cancelRefetch: false }) : undefined}
    />
  )
}
