import { useState } from "react"
import { useQuery } from "@tanstack/react-query"
import { useTranslation } from "react-i18next"
import { formatDateTime } from "@/lib/formatDateTime.js"
import { Card, CardContent } from "@/components/ui/card"
import { Button } from "@/components/ui/button"
import { protectedApi } from "@/api/protectedApi"
import { activeBranchOptions } from "@/features/organization/api/organizationQueries"
import { LoadingState } from "@/components/common/LoadingState"
import { EmptyState } from "@/components/common/EmptyState"
import { getReviewQueue } from "../api/reportApi"
import ReportDetail from "./ReportDetail"
import ReportReviewActions from "./ReportReviewActions"
import ReportQueryFallback from "./ReportQueryFallback"

export default function ReportReviewQueue({ scope, context }) {
  const { t, i18n } = useTranslation()

  // null은 미선택. 담당 지점이 1개뿐이면 그 지점을 초기 선택으로 사용한다
  const [pickedBranchId, setPickedBranchId] = useState(null)
  const [branchId, setBranchId] = useState("")
  const [opened, setOpened] = useState(false)
  const [page, setPage] = useState(0)
  const [selectedId, setSelectedId] = useState(null)
  const [message, setMessage] = useState("")

  // 선택 가능한 지점은 기존 지점 목록 API(GET /branches)를 사용한다.
  // 본사 관리자는 회사의 모든 지점, 그 외에는 소속 지점만 반환된다. 실제 검토 권한은 서버가 다시 확인한다
  const branches = useQuery(activeBranchOptions(protectedApi, context))
  const branchList = branches.data ?? []
  const inputBranchId = pickedBranchId ?? (branchList.length === 1 ? branchList[0].id : "")
  const branchName = id => branchList.find(branch => branch.id === id)?.name ?? null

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

  // 선택한 지점으로 승인 대기 목록 조회. 빈 값은 지점을 지정하지 않는 기존 조회와 같다
  function handleSearch(event) {
    event.preventDefault()

    if (
      inputBranchId &&
      (!/^[1-9]\d{0,18}$/.test(inputBranchId) ||
        BigInt(inputBranchId) > 9223372036854775807n ||
        branchName(inputBranchId) === null)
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
            className="flex flex-wrap items-end gap-2"
          >
            <label className="min-w-48 flex-1 space-y-1">
              <span className="block text-sm font-medium">{t("reports.branch")}</span>
              <select
                className="h-10 w-full rounded-md border bg-background px-3 text-sm"
                value={inputBranchId}
                disabled={branches.isPending && branches.fetchStatus === "fetching"}
                onChange={e => setPickedBranchId(e.target.value)}
              >
                <option value="">{t("reports.allBranches")}</option>
                {branchList.map(branch => (
                  <option key={branch.id} value={branch.id}>{branch.name}</option>
                ))}
              </select>
            </label>

            <Button type="submit">
              {t("reports.search")}
            </Button>
          </form>

          {/* 지점 목록을 불러오지 못해도 지점을 지정하지 않는 조회는 할 수 있다 */}
          {branches.isError && (
            <div role="status" className="flex flex-wrap items-center gap-2 text-sm text-muted-foreground">
              <span>{t("reports.branchLoadFailed")}</span>
              <Button
                type="button"
                variant="outline"
                size="sm"
                disabled={branches.isFetching}
                onClick={() => branches.refetch({ cancelRefetch: false })}
              >
                {t("common.retry")}
              </Button>
            </div>
          )}
          {branches.isSuccess && branchList.length === 0 && (
            <p role="status" className="text-sm text-muted-foreground">{t("reports.noBranches")}</p>
          )}

          {opened && (
            <p className="text-sm">
              <span className="text-muted-foreground">{t("reports.showingBranch")}</span>{" "}
              <strong className="wrap-anywhere">
                {branchId
                  ? branchName(branchId) ?? t("task.assignment.branchFallback", { id: branchId })
                  : t("reports.allBranches")}
              </strong>
            </p>
          )}

          {message && (
            <p role="status" className="text-success">
              {t(message)}
            </p>
          )}

          {opened && (
            <>
              {query.isPending && <LoadingState />}

              {query.isError && (
                <ReportQueryFallback query={query} />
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
                        {formatDateTime(report.submittedAt, i18n.resolvedLanguage) ?? t("common.dateUnavailable")}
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
              onOutcome={setMessage}
            />
          )}
        />
      )}
    </div>
  )
}
