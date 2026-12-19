import { useState, useEffect, useRef } from "react"
import { useTranslation } from "react-i18next"
import { useMutation, useQueryClient } from "@tanstack/react-query"
import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import { Textarea } from "@/components/ui/textarea"
import { Card, CardContent } from "@/components/ui/card"
import {
  uploadAttachment,
  deleteAttachment,
  submitReport,
} from "../api/reportApi"
import {
  assignmentDetailKey,
  assignmentVersionNumber,
  buildSubmitRequest,
  invalidateRelated,
  recheckQuery,
  refreshActive,
  reportRelatedKeys,
} from "../lib/reportAssignmentFlow"
import {
  classifyReportFailure,
  createActionGate,
  decideSubmitRecheck,
  getReportErrorKey,
} from "../lib/reportMutationOutcome"


// Long 타입 ID의 정밀도 손실을 방지하기 위해 문자열로 검증
function validId(id) {
  return /^[1-9]\d{0,18}$/.test(id) &&
    BigInt(id) <= 9223372036854775807n
}

// 업로드 전 사진의 형식과 용량 검증
function validPhoto(file) {
  return file.size > 0 &&
    file.size <= 5 * 1024 * 1024 &&
    ["image/jpeg", "image/png"].includes(file.type)
}

// 업로드한 사진의 미리보기
function PhotoPreview({ file }) {
  const image = useRef(null)

  useEffect(() => {
    // 브라우저에서 로컬 파일을 표시할 임시 주소 생성
    const url = URL.createObjectURL(file)
    image.current.src = url

    // 화면에서 사라질 때 메모리 해제
    return () => URL.revokeObjectURL(url)
  }, [file])

  return (
    <img
      ref={image}
      alt={file.name}
      className="h-32 w-full rounded-md object-cover"
    />
  )
}

export default function ReportSubmitForm({
  scope,
  context,
  assignment,
  refreshing = false,
  resubmit = false,
  onSubmitted,
  onOutcome,
}) {
  const { t } = useTranslation()
  const queryClient = useQueryClient()

  // 보고 대상 할당 ID는 서버에서 받은 최신 할당 상세의 값만 사용한다
  const assignmentId = assignment.id

  // 입력값과 사진 목록 관리
  const [memo, setMemo] = useState("")
  const [photos, setPhotos] = useState([])
  const [message, setMessage] = useState("")

  // 제출 결과 확인 단계: idle(조작 가능) / checking(재조회 중) / unknown(확인 실패)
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

  // 서버의 데이터를 변경하는 요청 관리
  const mutation = useMutation({
    mutationFn: action => action(),
    retry: false,
    gcTime: 0,
  })

  const busy = mutation.isPending || phase === "checking"
  const locked = phase !== "idle"

  // 중복 요청 방지. 실패해도 자동으로 다시 보내지 않는다
  function run(action, onSuccess, onFailure) {
    if (locked || !scope.ready) return
    if (!gate.enter()) return

    setMessage("")

    mutation.mutate(action, {
      onSuccess(data) {
        gate.leave()
        onSuccess(data)
      },
      onError(error) {
        gate.leave()
        onFailure(error, classifyReportFailure(error))
      },
    })
  }

  // 사진 업로드. 실패하면 목록은 그대로 두고 안내만 한다
  function handleUpload(event) {
    const file = event.target.files[0]
    event.target.value = ""

    if (!file) return

    if (!validPhoto(file) || photos.length >= 3) {
      setMessage("reports.invalidPhoto")
      return
    }

    run(
      () => uploadAttachment(assignmentId, file),
      response => {
        setPhotos(previous => [
          ...previous,
          { id: response.id, file },
        ])
      },
      (error, outcome) => {
        if (outcome === "cancelled") return
        // 서버에 임시 첨부가 생겼는지 알 수 없다. 목록에는 추가하지 않는다
        if (outcome === "uncertain" || outcome === "recheck") {
          setMessage("reportFlow.outcome.uploadUncertain")
          return
        }
        setMessage(getReportErrorKey(error))
      }
    )
  }

  // 서버에서 임시 첨부파일 삭제
  function handleDelete(id) {
    const remove = () =>
      setPhotos(previous =>
        previous.filter(photo => photo.id !== id)
      )

    run(
      () => deleteAttachment(id),
      remove,
      (error, outcome) => {
        if (outcome === "cancelled") return
        // 이미 없는 첨부는 목록에서도 제거한다
        if (error.status === 404) {
          remove()
          setMessage("reportFlow.outcome.deleteGone")
          return
        }
        // 409(이미 연결됨 등)와 불확실한 결과는 목록을 유지한다
        if (outcome === "uncertain" || outcome === "recheck") {
          setMessage("reportFlow.outcome.deleteUncertain")
          return
        }
        setMessage(getReportErrorKey(error))
      }
    )
  }

  // 보고서 제출 가능 여부 (할당 상세를 다시 조회하는 중에는 제출하지 않는다)
  const canSubmit =
    !refreshing &&
    !locked &&
    validId(assignmentId) &&
    assignmentVersionNumber(assignment) !== null &&
    memo.trim().length > 0 &&
    memo.length <= 10000 &&
    photos.length >= 1 &&
    photos.length <= 3 &&
    photos.every(photo => validId(photo.id))

  // 백엔드 ReportSubmitRequest DTO에 맞게 데이터 구성
  function handleSubmit(event) {
    event.preventDefault()

    if (!canSubmit || busy) return

    // 클릭 시점의 사용자·회사 캐시만 갱신 대상으로 고정한다
    const reportsKey = scope.baseKey
    const relatedKeys = reportRelatedKeys(context)
    const detailKey = assignmentDetailKey(context, assignmentId)
    const before = { status: assignment.status, version: assignment.version }

    // version은 URL이 아니라 최신 할당 상세의 값을 사용한다
    const request = buildSubmitRequest({ memo, photos, assignment })

    onOutcome?.("")

    run(
      () => submitReport(assignmentId, request),
      () => {
        setMessage("reports.success")

        // 성공한 보고서의 입력값 초기화
        setMemo("")
        setPhotos([])
        queryClient.invalidateQueries({
          queryKey: reportsKey,
        })
        // 할당 상세·목록과 대시보드도 최신 상태로 갱신한다
        invalidateRelated(queryClient, relatedKeys)
        onSubmitted?.()
      },
      (error, outcome) => {
        if (outcome === "cancelled") return

        // 409: 최신 상태를 다시 불러오고, 입력은 유지한 채 사용자가 다시 시도하게 한다
        if (outcome === "conflict" || outcome === "attachmentConflict") {
          onOutcome?.(
            outcome === "conflict"
              ? "reportFlow.outcome.conflict"
              : "reportFlow.errors.RPT_ATTACHMENT_CONFLICT"
          )
          recheckQuery(queryClient, detailKey)
          refreshActive(queryClient, [reportsKey])
          return
        }

        // 결과가 불확실하면 다시 보내지 않고 재조회로 제출 여부를 확인한다
        if (outcome === "uncertain" || outcome === "recheck") {
          confirmSubmission({ detailKey, before, reportsKey, relatedKeys })
          return
        }

        setMessage(getReportErrorKey(error))
      }
    )
  }

  // 재조회만 한다. 어떤 결과여도 자동으로 다시 제출하지 않는다
  async function confirmSubmission(target) {
    if (!gate.enter()) return

    setPhase("checking")
    onOutcome?.("reportFlow.outcome.checking")

    const latest = await recheckQuery(queryClient, target.detailKey)
    gate.leave()
    if (!alive.current) return

    refreshActive(queryClient, [target.reportsKey])
    const decision = decideSubmitRecheck(target.before, latest)

    if (decision === "unknown") {
      setPhase("unknown")
      onOutcome?.("reportFlow.outcome.recheckFailed")
      return
    }

    setPhase("idle")

    if (decision === "submitted") {
      // 공통 할당일 수 있으므로 누가 제출했는지는 단정하지 않는다
      invalidateRelated(queryClient, target.relatedKeys)
      onOutcome?.("reportFlow.outcome.alreadySubmitted")
      return
    }

    onOutcome?.(
      decision === "notSubmitted"
        ? "reportFlow.outcome.notSubmitted"
        : "reportFlow.outcome.conflict"
    )
  }

  // "다시 확인"은 재조회만 한다
  function handleRecheck() {
    if (phase !== "unknown") return

    confirmSubmission({
      detailKey: assignmentDetailKey(context, assignmentId),
      before: { status: assignment.status, version: assignment.version },
      reportsKey: scope.baseKey,
      relatedKeys: reportRelatedKeys(context),
    })
  }

  return (
    <Card>
      <CardContent>
        <form onSubmit={handleSubmit}>
          <fieldset
            disabled={busy || locked}
            className="space-y-5"
          >
            <h2 className="text-lg font-semibold">
              {t(resubmit ? "reportFlow.mode.resubmitTitle" : "reportFlow.mode.submitTitle")}
            </h2>

            <label className="block space-y-2">
              <span>{t("reports.memo")}</span>
              <Textarea
                value={memo}
                rows={6}
                maxLength={10000}
                onChange={e => setMemo(e.target.value)}
                required
              />
              <span className="text-sm text-muted-foreground">
                {memo.length} / 10000
              </span>
            </label>

            <label className="block space-y-2">
              <span>
                {t("reports.photos")} ({photos.length}/3)
              </span>
              <Input
                type="file"
                accept="image/jpeg,image/png"
                disabled={!validId(assignmentId) || photos.length >= 3}
                onChange={handleUpload}
              />
            </label>

            {/* 업로드된 사진 목록 및 삭제 버튼 */}
            <div className="grid grid-cols-2 gap-3 sm:grid-cols-3">
              {photos.map(photo => (
                <div key={photo.id} className="space-y-2">
                  <PhotoPreview file={photo.file} />
                  <Button
                    type="button"
                    variant="outline"
                    onClick={() => handleDelete(photo.id)}
                  >
                    {t("reports.delete")}
                  </Button>
                </div>
              ))}
            </div>

            <Button
              type="submit"
              disabled={!canSubmit || busy}
            >
              {t(resubmit ? "reportFlow.mode.resubmitButton" : "reports.submit")}
            </Button>
          </fieldset>

          {/* 결과를 확인하지 못했을 때는 재조회만 할 수 있다 */}
          {phase === "unknown" && (
            <Button
              type="button"
              variant="outline"
              className="mt-4"
              onClick={handleRecheck}
            >
              {t("reportFlow.outcome.recheck")}
            </Button>
          )}

          {busy && (
            <p role="status" className="mt-4">
              {t("common.loading")}
            </p>
          )}

          {message && (
            <p role="status" className="mt-4">
              {t(message)}
            </p>
          )}
        </form>
      </CardContent>
    </Card>
  )
}
