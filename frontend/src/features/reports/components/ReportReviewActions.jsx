import { useState } from "react"
import { useTranslation } from "react-i18next"
import { useMutation, useQueryClient } from "@tanstack/react-query"
import { Button } from "@/components/ui/button"
import { Textarea } from "@/components/ui/textarea"
import { getApiErrorKey } from "@/api/errorMessages"
import { approveReport, rejectReport } from "../api/reportApi"

export default function ReportReviewActions({
  report,
  onReviewed,
}) {
  const { t } = useTranslation()
  const queryClient = useQueryClient()

  const [reason, setReason] = useState("")
  const [message, setMessage] = useState("")
  const [locked, setLocked] = useState(false)

  // 승인 또는 반려 요청 처리
  const mutation = useMutation({
    mutationFn: reject => {
      if (reject) {
        return rejectReport(
          report.id,
          reason.trim(),
          report.version
        )
      }

      return approveReport(report.id, report.version)
    },

    retry: false,

    onSuccess() {
      // 승인 및 반려 후 보고서 조회 데이터 갱신
      queryClient.invalidateQueries({
        queryKey: ["reports"],
      })

      onReviewed?.()
    },

    onError(error) {
      // 처리 결과를 확인할 수 없는 경우 중복 요청 방지
      const unknown = error.dispatched &&
        (!error.status || error.status >= 500)

      if (unknown || error.status === 409) {
        setLocked(true)
      }

      setMessage(
        unknown
          ? "reports.unknown"
          : getApiErrorKey(error)
      )
    },
  })

  // 검토 대기 상태의 보고서만 처리 가능
  if (report.status !== "SUBMITTED") return null

  function handleReview(reject) {
    if (mutation.isPending || locked) return

    // 반려 사유는 필수이며 최대 1000자
    if (reject && (!reason.trim() || reason.length > 1000)) {
      return
    }

    const confirmKey = reject
      ? "reports.rejectConfirm"
      : "reports.approveConfirm"

    if (!window.confirm(t(confirmKey))) return

    setMessage("")
    mutation.mutate(reject)
  }

  return (
    <div className="space-y-4 border-t pt-4">
      <label className="block space-y-2">
        <span>{t("reports.rejectionReason")}</span>

        <Textarea
          value={reason}
          rows={3}
          maxLength={1000}
          disabled={mutation.isPending || locked}
          onChange={e => setReason(e.target.value)}
        />
      </label>

      <div className="flex gap-2">
        <Button
          type="button"
          disabled={mutation.isPending || locked}
          onClick={() => handleReview(false)}
        >
          {t("reports.approve")}
        </Button>

        <Button
          type="button"
          variant="destructive"
          disabled={
            mutation.isPending ||
            locked ||
            !reason.trim()
          }
          onClick={() => handleReview(true)}
        >
          {t("reports.reject")}
        </Button>
      </div>

      {message && (
        <p role="alert" className="text-sm text-destructive">
          {t(message)}
        </p>
      )}
    </div>
  )
}
