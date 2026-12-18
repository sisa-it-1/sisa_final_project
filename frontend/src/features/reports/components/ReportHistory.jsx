import { useState } from "react"
import { useQuery } from "@tanstack/react-query"
import { useTranslation } from "react-i18next"
import { Card, CardContent } from "@/components/ui/card"
import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import { EmptyState } from "@/components/common/EmptyState"
import { ErrorState } from "@/components/common/ErrorState"
import { LoadingState } from "@/components/common/LoadingState"
import { getApiErrorKey } from "@/api/errorMessages"
import { getReportHistory } from "../api/reportApi"
import ReportDetail from "./ReportDetail"

export default function ReportHistory({
  userId,
  initialAssignmentId = "",
}) {
  const { t } = useTranslation()

  // 검색창 입력값 관리
  const [inputId, setInputId] = useState(initialAssignmentId)

  // 실제 조회할 배정 ID와 페이지 번호 관리
  const [assignmentId, setAssignmentId] = useState(initialAssignmentId)
  const [page, setPage] = useState(0)

  // 상세 조회할 보고서 ID
  const [selectedId, setSelectedId] = useState(null)

  const query = useQuery({
    queryKey: ["reports", userId, "history", assignmentId, page],
    queryFn: ({ signal }) =>
      getReportHistory(assignmentId, {
        page,
        size: 10,
        signal,
      }),
    enabled: /^[1-9]\d{0,18}$/.test(assignmentId),
    gcTime: 0,
  })

  // 배정 ID를 입력하고 조회 버튼을 누를 때 검색
  function handleSearch(event) {
    event.preventDefault()

    if (!/^[1-9]\d{0,18}$/.test(inputId)) return
    if (BigInt(inputId) > 9223372036854775807n) return

    setAssignmentId(inputId)
    setPage(0)
    setSelectedId(null)

    // 기존과 동일한 조건인 경우에도 새로 조회
    if (inputId === assignmentId && page === 0) {
      query.refetch()
    }
  }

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

          <form
            onSubmit={handleSearch}
            className="flex gap-2"
          >
            <Input
              value={inputId}
              aria-label={t("reports.assignmentId")}
              placeholder={t("reports.assignmentId")}
              inputMode="numeric"
              maxLength={19}
              onChange={e => setInputId(e.target.value)}
            />

            <Button type="submit">
              {t("reports.search")}
            </Button>
          </form>

          {assignmentId && (
            <>
              {query.isPending && <LoadingState />}

              {query.isError && (
                <ErrorState
                  message={t(getApiErrorKey(query.error))}
                  onRetry={query.refetch}
                />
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
                          {t(`reports.${report.status}`)}
                        </span>
                      </div>

                      <div className="text-sm text-muted-foreground">
                        {t("reports.revision")} {report.revisionNo}
                        {" · "}
                        {new Date(report.submittedAt).toLocaleString()}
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
          userId={userId}
          reportId={selectedId}
        />
      )}
    </div>
  )
}
