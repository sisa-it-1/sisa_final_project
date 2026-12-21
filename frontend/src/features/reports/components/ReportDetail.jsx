import { useEffect, useRef, useState } from "react"
import { useQuery } from "@tanstack/react-query"
import { useTranslation } from "react-i18next"
import { formatDateTime } from "@/lib/formatDateTime.js"
import { StatusBadge } from "@/components/common/StatusBadge"
import { Card, CardContent } from "@/components/ui/card"
import { LoadingState } from "@/components/common/LoadingState"
import {
  getReportDetail,
  getAttachmentContent,
} from "../api/reportApi"
import ReportQueryFallback from "./ReportQueryFallback"
import ReportTranslation from "./ReportTranslation"

// 서버에 저장된 사진 조회
function ReportPhoto({ scope, attachment }) {
  const { t } = useTranslation()
  const image = useRef(null)
  // 조회는 성공했지만 이미지로 표시할 수 없는 경우 조회 실패와 구분해 안내한다
  const [broken, setBroken] = useState(false)

  const query = useQuery({
    queryKey: scope.attachmentKey(attachment.id),
    queryFn: ({ signal }) =>
      getAttachmentContent(attachment.id, signal),
    enabled: scope.ready,
    gcTime: 0,
  })

  // Blob 형태의 이미지 데이터를 화면에 표시
  useEffect(() => {
    if (!query.data || !image.current) return

    const url = URL.createObjectURL(query.data)
    image.current.src = url

    return () => URL.revokeObjectURL(url)
  }, [query.data])

  if (query.isPending) return <LoadingState />

  if (query.isError) {
    return (
      <ReportQueryFallback query={query} />
    )
  }

  if (broken) {
    return (
      <p role="status" className="flex h-40 items-center justify-center rounded-md border p-2 text-center text-sm text-muted-foreground">
        {t("reports.photoUnavailable")}
      </p>
    )
  }

  return (
    <img
      ref={image}
      onError={() => setBroken(true)}
      alt={attachment.originalName}
      className="h-40 w-full rounded-md object-contain"
    />
  )
}

// 보고서 상세 정보 조회 및 표시
export default function ReportDetail({
  scope,
  reportId,
  renderActions,
  title,
  highlight = false,
}) {
  const { t, i18n } = useTranslation()

  const query = useQuery({
    queryKey: scope.detailKey(reportId),
    queryFn: ({ signal }) =>
      getReportDetail(reportId, signal),
    enabled: scope.ready,
    gcTime: 0,
  })

  if (query.isPending) return <LoadingState />

  if (query.isError) {
    return (
      <ReportQueryFallback query={query} />
    )
  }

  const report = query.data

  return (
    <Card className={highlight ? "border-primary/40" : undefined}>
      <CardContent className="space-y-4">
        <div className="flex flex-wrap items-center gap-2">
          <h2 className="text-lg font-semibold">
            {title ?? t("reports.detail")}
          </h2>
          <StatusBadge domain="report" status={report.status} />
        </div>

        <dl className="grid gap-x-6 gap-y-1 text-sm sm:grid-cols-[auto_1fr]">
          <dt className="text-muted-foreground">{t("reports.revisionLabel")}</dt>
          <dd>{t("reports.revision", { revision: report.revisionNo })}</dd>
          <dt className="text-muted-foreground">{t("reports.submittedAt")}</dt>
          <dd>{formatDateTime(report.submittedAt, i18n.resolvedLanguage) ?? t("common.dateUnavailable")}</dd>
          {/* 승인·반려 결과는 API가 반환하는 검토 일시만 표시한다 (검토자 이름은 추측하지 않는다) */}
          {report.reviewedAt && (
            <>
              <dt className="text-muted-foreground">{t("reports.reviewedAt")}</dt>
              <dd>{formatDateTime(report.reviewedAt, i18n.resolvedLanguage) ?? t("common.dateUnavailable")}</dd>
            </>
          )}
        </dl>

        <div className="space-y-1">
          <h3 className="text-sm font-semibold">{t("reports.memo")}</h3>
          <p className="whitespace-pre-wrap break-words">
            {report.memo}
          </p>
        </div>

        {/* 반려된 보고서는 반려 사유 표시 */}
        {report.rejectionReason && (
          <div className="rounded-md border border-destructive p-3">
            <p className="font-semibold text-destructive">
              {t("reportFlow.translation.rejectionReason")}
            </p>
            <p className="whitespace-pre-wrap break-words">
              {report.rejectionReason}
            </p>
          </div>
        )}

        {/* 메모와 반려 사유 번역. 보고서가 바뀌면 이전 번역을 지운다 */}
        <ReportTranslation
          key={report.id}
          scope={scope}
          report={report}
          reloading={query.isFetching}
          onReload={() => query.refetch({ cancelRefetch: false })}
        />

        {/* 보고서에 연결된 첨부 사진 표시 */}
        {report.attachments.length > 0 && (
          <h3 className="text-sm font-semibold">{t("reports.photos")}</h3>
        )}
        <div className="grid grid-cols-2 gap-3 sm:grid-cols-3">
          {report.attachments.map(attachment => (
            <ReportPhoto
              key={attachment.id}
              scope={scope}
              attachment={attachment}
            />
          ))}
        </div>

        {/* 추후 승인 및 반려 버튼을 표시할 영역 */}
        {renderActions?.(report)}
      </CardContent>
    </Card>
  )
}