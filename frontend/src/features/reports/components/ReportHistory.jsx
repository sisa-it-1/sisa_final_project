import { useState } from "react"
import { useQuery } from "@tanstack/react-query"
import { useTranslation } from "react-i18next"
import { formatDateTime } from "@/lib/formatDateTime.js"
import { ChevronDown, ChevronUp } from "lucide-react"
import { StatusBadge } from "@/components/common/StatusBadge"
import { latestReportId } from "@/lib/workStatus.js"
import { cn } from "@/lib/utils"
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

  // 이력은 revisionNo 내림차순(RPT-API-05). 최신 보고는 1페이지에서만 표시한다.
  // 열람 범위(ALL / OWN_ONLY)로 좁혀진 결과이므로 "열람 가능한 최신"으로 표시한다
  const latestId = query.isSuccess ? latestReportId(page, query.data.items) : null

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
                  {query.data.items.length === 0 && <EmptyState title={t("reports.noReports")} />}

                  {/* 보고서 이력 목록. 최신 보고(1페이지의 최대 revision)와 과거 보고를 구분하고, 선택하면 그 자리에서 펼친다 */}
                  <ul className="space-y-2">
                    {query.data.items.map(report => {
                      const latest = report.id === latestId
                      const open = selectedId === report.id
                      return (
                        <li key={report.id} className="space-y-2">
                          <button
                            type="button"
                            aria-pressed={open}
                            aria-expanded={open}
                            onClick={() => setSelectedId(open ? null : report.id)}
                            className={cn(
                              "flex w-full flex-wrap items-center justify-between gap-2 rounded-md border p-4 text-left hover:bg-muted",
                              latest && "border-primary/40 bg-primary/5",
                            )}
                          >
                            <span className="flex flex-wrap items-center gap-2">
                              <strong>{t("reports.revision", { revision: report.revisionNo })}</strong>
                              {latest && (
                                <span className="rounded-full bg-primary px-2 py-0.5 text-xs font-semibold text-primary-foreground">
                                  {t("reports.latestBadge")}
                                </span>
                              )}
                              <StatusBadge domain="report" status={report.status} />
                            </span>
                            <span className="flex items-center gap-2 text-sm text-muted-foreground">
                              {formatDateTime(report.submittedAt, i18n.resolvedLanguage) ?? t("common.dateUnavailable")}
                              {open
                                ? <ChevronUp aria-hidden="true" className="size-4" />
                                : <ChevronDown aria-hidden="true" className="size-4" />}
                            </span>
                          </button>

                          {/* 목록에서 선택한 보고서의 상세 정보 */}
                          {open && (
                            <ReportDetail
                              key={report.id}
                              scope={scope}
                              reportId={report.id}
                            />
                          )}
                        </li>
                      )
                    })}
                  </ul>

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
    </div>
  )
}
