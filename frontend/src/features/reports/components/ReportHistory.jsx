import { useState } from "react"
import { useQuery } from "@tanstack/react-query"
import { useTranslation } from "react-i18next"
import { formatDateTime } from "@/lib/formatDateTime.js"
import { reportStatusLabel } from "../lib/reportStatusLabel.js"
import { Card, CardContent } from "@/components/ui/card"
import { Button } from "@/components/ui/button"
import { EmptyState } from "@/components/common/EmptyState"
import { LoadingState } from "@/components/common/LoadingState"
import { getReportHistory } from "../api/reportApi"
import ReportDetail from "./ReportDetail"
import ReportQueryFallback from "./ReportQueryFallback"

export default function ReportHistory({
  scope,
  assignmentId = "",
}) {
  const { t, i18n } = useTranslation()

  // 조회할 배정 ID는 URL의 값으로 고정하고 페이지 번호만 관리한다
  const [page, setPage] = useState(0)

  // 상세 조회할 보고서 ID
  const [selectedId, setSelectedId] = useState(null)

  const query = useQuery({
    queryKey: scope.historyKey(assignmentId, page),
    queryFn: ({ signal }) =>
      getReportHistory(assignmentId, {
        page,
        size: 10,
        signal,
      }),
    enabled: scope.ready && /^[1-9]\d{0,18}$/.test(assignmentId),
    gcTime: 0,
  })

  // 페이지 이동 시 선택된 상세 보고서 초기화
  function movePage(nextPage) {
    setPage(nextPage)
    setSelectedId(null)
  }

  return (
    <div className="space-y-4">
      <Card>
        <CardContent className="space-y-4">
          <h2 className="text-lg font-semibold">
            {t("reports.history")}
          </h2>

          {assignmentId && (
            <>
              {query.isPending && <LoadingState />}

              {query.isError && (
                <ReportQueryFallback query={query} />
              )}

              {query.isSuccess && (
                <>
                  {query.data.items.length === 0 && <EmptyState />}

                  {/* 보고서 이력 목록 */}
                  {query.data.items.map(report => (
                    <button
                      key={report.id}
                      type="button"
                      aria-pressed={selectedId === report.id}
                      onClick={() => setSelectedId(report.id)}
                      className="block w-full rounded-md border p-4 text-left hover:bg-muted"
                    >
                      <div className="flex justify-between">
                        <strong>#{report.id}</strong>
                        <span>
                          {reportStatusLabel(t, report.status)}
                        </span>
                      </div>

                      <div className="text-sm text-muted-foreground">
                        {t("reports.revision", { revision: report.revisionNo })}
                        {" · "}
                        {formatDateTime(report.submittedAt, i18n.resolvedLanguage) ?? t("common.dateUnavailable")}
                      </div>
                    </button>
                  ))}

                  {/* 페이지 이동 */}
                  {query.data.totalPages > 0 && (
                    <div className="flex items-center justify-between">
                      <Button
                        type="button"
                        variant="outline"
                        disabled={page === 0}
                        onClick={() => movePage(page - 1)}
                      >
                        {t("reports.previous")}
                      </Button>

                      <span>
                        {page + 1} / {query.data.totalPages}
                      </span>

                      <Button
                        type="button"
                        variant="outline"
                        disabled={page + 1 >= query.data.totalPages}
                        onClick={() => movePage(page + 1)}
                      >
                        {t("reports.next")}
                      </Button>
                    </div>
                  )}
                </>
              )}
            </>
          )}
        </CardContent>
      </Card>

      {/* 목록에서 선택한 보고서의 상세 정보 */}
      {selectedId && (
        <ReportDetail
          key={selectedId}
          scope={scope}
          reportId={selectedId}
        />
      )}
    </div>
  )
}
