import { useTranslation } from "react-i18next"
import { useOutletContext, useSearchParams } from "react-router"
import { PageHeader } from "@/components/layout/PageHeader"
import { reportQueryScope } from "@/features/reports/lib/reportQueryScope"
import { parseAssignmentParam, parseReviewBranchParam } from "@/features/reports/lib/reportAssignmentFlow"
import ReportAssignmentPanel, {
  ReportAssignmentGuide,
} from "@/features/reports/components/ReportAssignmentPanel"
import ReportHistory from "@/features/reports/components/ReportHistory"
import ReportReviewQueue from "@/features/reports/components/ReportReviewQueue"

export default function ReportPage() {
  const { t } = useTranslation()
  // 사용자와 회사는 TenantRequired가 검증한 문맥에서만 받는다
  const context = useOutletContext()
  const scope = reportQueryScope(context)
  const [params] = useSearchParams()

  if (!scope.ready) return null

  // 업무 배정 화면에서 전달받은 할당 ID만 사용한다.
  // assignmentVersion은 무시하고 최신 할당 상세의 version을 사용한다
  const assignmentId = parseAssignmentParam(params.get("assignmentId"))
  // 대시보드에서 전달된 승인 대기 지점 지정. 사용 가능 여부는 승인 대기열이 HQ_ADMIN 여부와 지점 목록으로 확인한다
  const reviewRequest = parseReviewBranchParam(params)
  const reviewKey = reviewRequest ? reviewRequest.branchId ?? "invalid" : null

  // 회사가 바뀌면 입력과 선택 상태를 모두 새로 만든다
  return (
    <div className="max-w-3xl space-y-6">
      <PageHeader title={t("reports.title")} />

      {assignmentId ? (
        <>
          <ReportAssignmentPanel
            key={JSON.stringify([scope.userId, scope.tenantId, assignmentId, "submission"])}
            scope={scope}
            context={context}
            assignmentId={assignmentId}
          />
          <ReportHistory
            key={JSON.stringify([scope.userId, scope.tenantId, assignmentId, "history"])}
            scope={scope}
            assignmentId={assignmentId}
          />
        </>
      ) : (
        <ReportAssignmentGuide />
      )}

      {/* 승인 대기열은 할당 ID와 관계없이 기존과 같은 조건으로 표시한다 */}
      <ReportReviewQueue
        key={JSON.stringify([scope.userId, scope.tenantId, reviewKey])}
        scope={scope}
        context={context}
        reviewRequest={reviewRequest}
      />
    </div>
  )
}
