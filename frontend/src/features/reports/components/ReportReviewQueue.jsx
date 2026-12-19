import { useState } from "react"
import { useQuery } from "@tanstack/react-query"
import { useTranslation } from "react-i18next"
import { Card, CardContent } from "@/components/ui/card"
import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import { LoadingState } from "@/components/common/LoadingState"
import { ErrorState } from "@/components/common/ErrorState"
import { EmptyState } from "@/components/common/EmptyState"
import { getApiErrorKey } from "@/api/errorMessages"
import { getReviewQueue } from "../api/reportApi"
import ReportDetail from "./ReportDetail"
import ReportReviewActions from "./ReportReviewActions"

export default function ReportReviewQueue({ scope, context }) {
  const { t } = useTranslation()

  const [inputBranchId, setInputBranchId] = useState("")
  const [branchId, setBranchId] = useState("")
  const [opened, setOpened] = useState(false)
  const [page, setPage] = useState(0)
  const [selectedId, setSelectedId] = useState(null)
  const [message, setMessage] = useState("")

  // 현재 사용자가 검토할 수 있는 보고서 목록
  const query = useQuery({
    queryKey: scope.queueKey(branchId, page),

    queryFn: ({ signal }) =>
      getReviewQueue({
        branchId: branchId || undefined,
        page,
        size: 10,
        signal,
      }),

    // 조회 버튼을 누른 이후에만 API 호출
    enabled: scope.ready && opened,
    gcTime: 0,
  })

  // 지점 ID로 승인 대기 목록 조회
  function handleSearch(event) {
    event.preventDefault()

    if (
      inputBranchId &&
      (!/^[1-9]\d{0,18}$/.test(inputBranchId) ||
        BigInt(inputBranchId) > 9223372036854775807n)
    ) {
      return
    }

    setOpened(true)
    setBranchId(inputBranchId)
    setPage(0)
    setSelectedId(null)
    setMessage("")

    if (
      opened &&
      branchId === inputBranchId &&
      page === 0
    ) {
      query.refetch()
    }
  }

  // 승인 또는 반려 작업 완료
  function handleReviewed() {
    setMessage("reports.reviewSuccess")
    setSelectedId(null)
    setPage(0)
  }

  function movePage(nextPage) {
    setPage(nextPage)
    setSelectedId(null)
  }

  return (
    <div className="space-y-4">
      <Card>
        <CardContent className="space-y-4">
          <h2 className="text-lg font-semibold">
            {t("reports.reviewQueue")}
          </h2>

          <form
            onSubmit={handleSearch}
            className="flex gap-2"
          >
            <Input
              value={inputBranchId}
              aria-label={t("reports.branchId")}
              placeholder={t("reports.branchId")}
              inputMode="numeric"
              maxLength={19}
              onChange={e => setInputBranchId(e.target.value)}
            />

            <Button type="submit">
              {t("reports.search")}
            </Button>
          </form>

          {message && (
            <p role="status" className="text-success">
              {t(message)}
            </p>
          )}

          {opened && (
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

                  {/* 승인 대기 보고서 목록 */}
                  {query.data.items.map(report => (
                    <button
                      key={report.id}
                      type="button"
                      aria-pressed={selectedId === report.id}
                      onClick={() => setSelectedId(report.id)}
                      className="block w-full rounded-md border p-4 text-left hover:bg-muted"
                    >
                      <p className="font-semibold">
                        #{report.id}
                      </p>

                      <p className="text-sm text-muted-foreground">
                        {t("reports.assignmentId")} —{" "}
                        {report.assignmentId}
                      </p>

                      <p className="text-sm">
                        {new Date(report.submittedAt).toLocaleString()}
                      </p>
                    </button>
                  ))}

                  {/* 페이지 이동 */}
                  {(query.data.totalPages > 0 || page > 0) && (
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
                        {page + 1} / {Math.max(1, query.data.totalPages)}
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

      {/* 선택된 보고서 상세 정보 및 검토 버튼 */}
      {selectedId && (
        <ReportDetail
          key={selectedId}
          scope={scope}
          reportId={selectedId}
          renderActions={report => (
            <ReportReviewActions
              scope={scope}
              context={context}
              report={report}
              onReviewed={handleReviewed}
            />
          )}
        />
      )}
    </div>
  )
}
