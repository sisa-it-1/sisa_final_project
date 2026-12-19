import { useState, useEffect, useRef } from "react"
import { useTranslation } from "react-i18next"
import { useMutation, useQueryClient } from "@tanstack/react-query"
import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import { Textarea } from "@/components/ui/textarea"
import { Card, CardContent } from "@/components/ui/card"
import { getApiErrorKey } from "@/api/errorMessages"
import {
  uploadAttachment,
  deleteAttachment,
  submitReport,
} from "../api/reportApi"
import {
  assignmentVersionNumber,
  buildSubmitRequest,
  invalidateRelated,
  reportRelatedKeys,
} from "../lib/reportAssignmentFlow"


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
}) {
  const { t } = useTranslation()
  const queryClient = useQueryClient()

  // 보고 대상 할당 ID는 서버에서 받은 최신 할당 상세의 값만 사용한다
  const assignmentId = assignment.id

  // 입력값과 사진 목록 관리
  const [memo, setMemo] = useState("")
  const [photos, setPhotos] = useState([])
  const [message, setMessage] = useState("")
  const [uncertain, setUncertain] = useState(false)

  // 서버의 데이터를 변경하는 요청 관리
  const mutation = useMutation({
    mutationFn: action => action(),
    retry: false,
    gcTime: 0,
  })

  const busy = mutation.isPending

  // 중복 요청 방지 및 오류 처리
  function run(action, onSuccess, isSubmit = false) {
    if (busy || uncertain || !scope.ready) return

    setMessage("")

    mutation.mutate(action, {
      onSuccess,
      onError(error) {
        const unknown = error.dispatched &&
          (!error.status || error.status >= 500)

        // 제출 결과가 불분명할 경우 중복 제출 방지
        if (unknown && isSubmit) {
          setUncertain(true)
        }

        setMessage(
          unknown
            ? "reports.unknown"
            : getApiErrorKey(error)
        )
      },
    })
  }

  // 사진 업로드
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
      }
    )
  }

  // 서버에서 임시 첨부파일 삭제
  function handleDelete(id) {
    run(
      () => deleteAttachment(id),
      () => {
        setPhotos(previous =>
          previous.filter(photo => photo.id !== id)
        )
      }
    )
  }

  // 보고서 제출 가능 여부 (할당 상세를 다시 조회하는 중에는 제출하지 않는다)
  const canSubmit =
    !refreshing &&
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

    if (!canSubmit) return

    // 클릭 시점의 사용자·회사 캐시만 갱신 대상으로 고정한다
    const reportsKey = scope.baseKey
    const relatedKeys = reportRelatedKeys(context)

    // version은 URL이 아니라 최신 할당 상세의 값을 사용한다
    const request = buildSubmitRequest({ memo, photos, assignment })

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
      true
    )
  }

  return (
    <Card>
      <CardContent>
        <form onSubmit={handleSubmit}>
          <fieldset
            disabled={busy || uncertain}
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
