import { useQuery } from "@tanstack/react-query"
import { useTranslation } from "react-i18next"
import { Card, CardContent } from "@/components/ui/card"
import { LoadingState } from "@/components/common/LoadingState"
import { latestReportId } from "@/lib/workStatus.js"
import { getReportHistory } from "../api/reportApi"
import { reportQueryScope } from "../lib/reportQueryScope"
import ReportDetail from "./ReportDetail"
import ReportHistory from "./ReportHistory"
import ReportQueryFallback from "./ReportQueryFallback"

// 割当業務詳細で最新の報告と報告履歴を表示する。
// 既存の報告 API（RPT-API-05/06）と、利用者・会社ごとのキャッシュキーだけを使う
export default function AssignmentReportSection({ context, assignmentId }) {
  const scope = reportQueryScope(context)
  if (!scope.ready) return null
  return (
    <div className="space-y-4">
      <LatestReport scope={scope} assignmentId={assignmentId} />
      <ReportHistory scope={scope} assignmentId={assignmentId} />
    </div>
  )
}

function LatestReport({ scope, assignmentId }) {
  const { t } = useTranslation()

  // ReportHistory の 1 ページ目と同じキー・条件で取得し、同じ要求を共有する。
  // 履歴は revisionNo の降順なので、最新の報告は 1 ページ目にある
  const query = useQuery({
    queryKey: scope.historyKey(assignmentId, 0),
    queryFn: ({ signal }) => getReportHistory(assignmentId, { page: 0, size: 10, signal }),
    enabled: scope.ready && /^[1-9]\d{0,18}$/.test(assignmentId),
    gcTime: 0,
  })

  if (query.isPending) {
    return (
      <Card>
        <CardContent>
          <h2 className="text-lg font-semibold">{t("reports.latest")}</h2>
          <LoadingState />
        </CardContent>
      </Card>
    )
  }

  // 取得失敗（権限なし・通信エラーなど）を「報告なし」として扱わない
  if (query.isError) {
    return (
      <Card>
        <CardContent className="space-y-2">
          <h2 className="text-lg font-semibold">{t("reports.latest")}</h2>
          <ReportQueryFallback query={query} />
        </CardContent>
      </Card>
    )
  }

  const latestId = latestReportId(0, query.data?.items)
  if (latestId === null) {
    return (
      <Card>
        <CardContent className="space-y-2">
          <h2 className="text-lg font-semibold">{t("reports.latest")}</h2>
          <p role="status" className="text-sm text-muted-foreground">{t("reports.noReports")}</p>
        </CardContent>
      </Card>
    )
  }

  return <ReportDetail key={latestId} scope={scope} reportId={latestId} title={t("reports.latest")} highlight />
}
