// COM-01 掲示板一覧
import { useTranslation } from "react-i18next"
import { getCommunityErrorKey } from "@/features/community/lib/communityErrors"
import { EmptyState } from "@/components/common/EmptyState"
import { ErrorState } from "@/components/common/ErrorState"
import { LoadingState } from "@/components/common/LoadingState"
import { PageHeader } from "@/components/layout/PageHeader"
import { BoardList } from "@/features/community/components/BoardList"
import { useBoards } from "@/features/community/hooks/useCommunityQueries"

export default function BoardListPage() {
  const { t } = useTranslation()
  const { data: boards, isPending, error, refetch, isFetching } = useBoards()

  let content
  if (isPending) {
    content = <LoadingState />
  } else if (error) {
    content = <ErrorState message={t(getCommunityErrorKey(error))} onRetry={refetch} retrying={isFetching} />
  } else if (boards.length === 0) {
    content = <EmptyState />
  } else {
    content = <BoardList boards={boards} />
  }

  return (
    <div className="mx-auto max-w-3xl">
      <PageHeader
        title={t("community.boards.title")}
        description={t("community.boards.description")}
        className="mb-6"
      />
      {content}
    </div>
  )
}