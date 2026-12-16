import { useTranslation } from "react-i18next"
import { useSearchParams } from "react-router"
import { PageHeader } from "@/components/layout/PageHeader"
import { useAuth } from "@/features/auth/hooks/useAuth"
import ReportSubmitForm from "@/features/reports/components/ReportSubmitForm"
import ReportHistory from "@/features/reports/components/ReportHistory"
import ReportReviewQueue from "@/features/reports/components/ReportReviewQueue"

export default function ReportPage() {
  const { t } = useTranslation()
  const { user } = useAuth()
  const [params] = useSearchParams()

  if (!user) return null

  // 업무 배정 화면에서 전달받을 ID와 버전
  const assignmentId = params.get("assignmentId") ?? ""
  const version = params.get("assignmentVersion") ?? ""

  return (
    <div className="max-w-3xl space-y-6">
      <PageHeader title={t("reports.title")} />

      <ReportSubmitForm
        key={JSON.stringify([user.userId, assignmentId, version])}
        initialAssignmentId={assignmentId}
        initialVersion={version}
      />
      <ReportHistory
        key={JSON.stringify([user.userId, assignmentId])}
        userId={user.userId}
        initialAssignmentId={assignmentId}
      />
      <ReportReviewQueue
        key={user.userId}
        userId={user.userId}
      />
    </div>
  )
}
