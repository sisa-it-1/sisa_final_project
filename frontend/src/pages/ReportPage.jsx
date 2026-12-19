import { useTranslation } from "react-i18next"
import { useOutletContext, useSearchParams } from "react-router"
import { PageHeader } from "@/components/layout/PageHeader"
import { reportQueryScope } from "@/features/reports/lib/reportQueryScope"
import ReportSubmitForm from "@/features/reports/components/ReportSubmitForm"
import ReportHistory from "@/features/reports/components/ReportHistory"
import ReportReviewQueue from "@/features/reports/components/ReportReviewQueue"

export default function ReportPage() {
  const { t } = useTranslation()
  // 사용자와 회사는 TenantRequired가 검증한 문맥에서만 받는다
  const context = useOutletContext()
  const scope = reportQueryScope(context)
  const [params] = useSearchParams()

  if (!scope.ready) return null

  // 업무 배정 화면에서 전달받을 ID와 버전
  const assignmentId = params.get("assignmentId") ?? ""
  const version = params.get("assignmentVersion") ?? ""

  // 회사가 바뀌면 입력과 선택 상태를 모두 새로 만든다
  return (
    <div className="max-w-3xl space-y-6">
      <PageHeader title={t("reports.title")} />

      <ReportSubmitForm
        key={JSON.stringify([scope.userId, scope.tenantId, assignmentId, version])}
        scope={scope}
        initialAssignmentId={assignmentId}
        initialVersion={version}
      />
      <ReportHistory
        key={JSON.stringify([scope.userId, scope.tenantId, assignmentId])}
        scope={scope}
        initialAssignmentId={assignmentId}
      />
      <ReportReviewQueue
        key={JSON.stringify([scope.userId, scope.tenantId])}
        scope={scope}
      />
    </div>
  )
}
