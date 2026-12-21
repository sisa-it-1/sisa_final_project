import { useEffect, useRef, useState } from "react"
import { useTranslation } from "react-i18next"
import { useMutation, useQueryClient } from "@tanstack/react-query"
import { Button } from "@/components/ui/button"
import { Textarea } from "@/components/ui/textarea"
import { approveReport, rejectReport } from "../api/reportApi"
import {
  invalidateRelated,
  recheckQuery,
  refreshActive,
  reportRelatedKeys,
} from "../lib/reportAssignmentFlow"
import {
  classifyReportFailure,
  createActionGate,
  decideReviewRecheck,
  getReportErrorKey,
} from "../lib/reportMutationOutcome"

export default function ReportReviewActions({
  scope,
  context,
  report,
  onReviewed,
  onOutcome,
}) {
  const { t } = useTranslation()
  const queryClient = useQueryClient()

  const [reason, setReason] = useState("")
  const [message, setMessage] = useState("")

  // 결과 확인 단계: idle(조작 가능) / checking(재조회 중) / unknown(확인 실패)
  const [phase, setPhase] = useState("idle")

  // 렌더링을 기다리지 않고 동기적으로 중복 실행을 막는다
  const [gate] = useState(() => createActionGate())

  // 화면이 사라진 뒤(회사 전환 등)에 늦게 끝난 재조회가 화면이나 캐시를 바꾸지 않게 한다
  const alive = useRef(true)
  useEffect(() => {
    alive.current = true
    return () => {
      alive.current = false
    }
  }, [])

  // 승인 또는 반려 요청 처리
  const mutation = useMutation({
    mutationFn: ({ reject, rejectReason }) => {
      if (reject) {
        return rejectReport(
          report.id,
          rejectReason,
          report.version
        )
      }

      return approveReport(report.id, report.version)
    },

    retry: false,
  })

  // 검토 대기 상태의 보고서만 처리 가능
  if (report.status !== "SUBMITTED") return null

  const busy = mutation.isPending || phase === "checking"
  const locked = phase !== "idle"

  function handleReview(reject) {
    if (busy || locked || !scope.ready) return

    // 반려 사유는 필수이며 최대 1000자
    if (reject && (!reason.trim() || reason.length > 1000)) {
      return
    }

    const confirmKey = reject
      ? "reports.rejectConfirm"
      : "reports.approveConfirm"

    if (!window.confirm(t(confirmKey))) return

    // 확인 창이 떠 있는 동안 눌린 다른 버튼과도 겹치지 않게 한다
    if (!gate.enter()) return

    // 클릭 시점의 사용자·회사 캐시만 갱신 대상으로 고정한다
    const reportsKey = scope.baseKey
    const relatedKeys = reportRelatedKeys(context)
    const target = {
      detailKey: scope.detailKey(report.id),
      before: { status: report.status, version: report.version },
      reportsKey,
      relatedKeys,
    }

    setMessage("")
    onOutcome?.("")
    // 호출 단위 콜백은 화면이 사라진 뒤(회사 전환 등)에는 실행되지 않는다
    mutation.mutate(
      { reject, rejectReason: reason.trim() },
      {
        onSuccess() {
          gate.leave()
          // 승인 및 반려 후 보고서 조회 데이터 갱신
          queryClient.invalidateQueries({
            queryKey: reportsKey,
          })
          // 해당 할당 상세·목록과 대시보드도 최신 상태로 갱신한다
          invalidateRelated(queryClient, relatedKeys)

          onReviewed?.()
        },

        onError(error) {
          gate.leave()
          const outcome = classifyReportFailure(error)

          if (outcome === "cancelled") return

          // 409: 최신 상태를 다시 불러오고 사용자가 내용을 확인한 뒤 다시 시도하게 한다
          if (outcome === "conflict" || outcome === "attachmentConflict") {
            onOutcome?.("reportFlow.outcome.conflict")
            recheckQuery(queryClient, target.detailKey)
            refreshActive(queryClient, [reportsKey])
            invalidateRelated(queryClient, relatedKeys)
            return
          }

          // 결과가 불확실하면 다시 보내지 않고 재조회로 처리 여부를 확인한다
          if (outcome === "uncertain" || outcome === "recheck") {
            confirmReview(target)
            return
          }

          setMessage(getReportErrorKey(error))
        },
      }
    )
  }

  // 재조회만 한다. 어떤 결과여도 자동으로 다시 승인·반려하지 않는다
  async function confirmReview(target) {
    if (!gate.enter()) return

    setPhase("checking")
    setMessage("reportFlow.outcome.checking")

    const latest = await recheckQuery(queryClient, target.detailKey)
    gate.leave()
    if (!alive.current) return

    refreshActive(queryClient, [target.reportsKey])
    const decision = decideReviewRecheck(target.before, latest)

    if (decision === "unknown") {
      setPhase("unknown")
      setMessage("reportFlow.outcome.recheckFailed")
      return
    }

    setPhase("idle")
    setMessage("")

    if (decision === "processed") {
      invalidateRelated(queryClient, target.relatedKeys)
      onOutcome?.("reportFlow.outcome.alreadyReviewed")
      return
    }

    onOutcome?.(
      decision === "notProcessed"
        ? "reportFlow.outcome.notReviewed"
        : "reportFlow.outcome.conflict"
    )
  }

  // "다시 확인"은 재조회만 한다
  function handleRecheck() {
    if (phase !== "unknown") return

    confirmReview({
      detailKey: scope.detailKey(report.id),
      before: { status: report.status, version: report.version },
      reportsKey: scope.baseKey,
      relatedKeys: reportRelatedKeys(context),
    })
  }

  return (
    <div className="space-y-4 border-t pt-4">
      <label className="block space-y-2">
        <span>{t("reportFlow.translation.rejectionReason")}</span>

        <Textarea
          value={reason}
          rows={3}
          maxLength={1000}
          disabled={busy || locked}
          onChange={e => setReason(e.target.value)}
        />
      </label>

      <div className="flex gap-2">
        <Button
          type="button"
          disabled={busy || locked}
          onClick={() => handleReview(false)}
        >
          {t("reports.approve")}
        </Button>

        <Button
          type="button"
          variant="destructive"
          disabled={
            busy ||
            locked ||
            !reason.trim()
          }
          onClick={() => handleReview(true)}
        >
          {t("reports.reject")}
        </Button>

        {/* 결과를 확인하지 못했을 때는 재조회만 할 수 있다 */}
        {phase === "unknown" && (
          <Button
            type="button"
            variant="outline"
            onClick={handleRecheck}
          >
            {t("reportFlow.outcome.recheck")}
          </Button>
        )}
      </div>

      {message && (
        <p role="alert" className="text-sm text-destructive">
          {t(message)}
        </p>
      )}
    </div>
  )
}
