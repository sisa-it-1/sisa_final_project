// COM-02 投稿一覧（検索は発表前の範囲から外したため、ページ移動のみ）
import { ChevronLeft, ChevronRight, PenLine } from "lucide-react"
import { useTranslation } from "react-i18next"
import { Link, useParams, useSearchParams } from "react-router"
import { getCommunityErrorKey } from "@/features/community/lib/communityErrors"
import { EmptyState } from "@/components/common/EmptyState"
import { ErrorState } from "@/components/common/ErrorState"
import { LoadingState } from "@/components/common/LoadingState"
import { PageHeader } from "@/components/layout/PageHeader"
import { Button } from "@/components/ui/button"
import { PostList } from "@/features/community/components/PostList"
import { useBoard, usePosts } from "@/features/community/hooks/useCommunityQueries"

export default function PostListPage() {
  const { t } = useTranslation()
  const { boardId } = useParams()
  const [searchParams, setSearchParams] = useSearchParams()
  const page = Math.max(0, Number.parseInt(searchParams.get("page") ?? "0", 10) || 0)

  const board = useBoard(boardId)
  const posts = usePosts(boardId, page)

  function movePage(nextPage) {
    const next = new URLSearchParams(searchParams)
    next.set("page", String(nextPage))
    setSearchParams(next)
  }

  function retry() {
    board.refetch()
    posts.refetch()
  }

  const error = board.error ?? posts.error
  let content
  if (board.isPending || posts.isPending) {
    content = <LoadingState />
  } else if (error) {
    content = (
      <ErrorState
        message={t(getCommunityErrorKey(error))}
        onRetry={retry}
        retrying={board.isFetching || posts.isFetching}
      />
    )
  } else if (posts.data.items.length === 0) {
    content = (
      <EmptyState
        title={t("community.posts.emptyTitle")}
        description={t("community.posts.emptyDescription")}
      />
    )
  } else {
    const { totalPages } = posts.data
    content = (
      <>
        <PostList posts={posts.data.items} />
        <nav aria-label={t("community.posts.pagination")} className="mt-4 flex items-center justify-center gap-3">
          <Button
            variant="outline"
            size="icon"
            disabled={page <= 0}
            onClick={() => movePage(page - 1)}
            aria-label={t("community.posts.previous")}
          >
            <ChevronLeft aria-hidden="true" />
          </Button>
          <span className="text-sm">{page + 1} / {totalPages}</span>
          <Button
            variant="outline"
            size="icon"
            disabled={page + 1 >= totalPages}
            onClick={() => movePage(page + 1)}
            aria-label={t("community.posts.next")}
          >
            <ChevronRight aria-hidden="true" />
          </Button>
        </nav>
      </>
    )
  }

  return (
    <div className="mx-auto max-w-3xl">
      <Link to="/community" className="mb-2 inline-flex min-h-11 items-center gap-1 text-sm text-primary hover:underline">
        <ChevronLeft aria-hidden="true" className="size-4" />
        {t("community.boards.back")}
      </Link>
      <PageHeader
        title={board.data?.name ?? t("community.posts.title")}
        className="mb-6"
        actions={board.data && (
          <Button asChild>
            <Link to={`/community/boards/${boardId}/posts/new`}>
              <PenLine aria-hidden="true" />
              {t("community.posts.write")}
            </Link>
          </Button>
        )}
      />
      {content}
    </div>
  )
}