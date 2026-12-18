// COM-04 投稿詳細（コメント・翻訳は次に追加する）
import { ChevronLeft, PenLine, Trash2 } from "lucide-react"
import { useTranslation } from "react-i18next"
import { Link, useNavigate, useParams } from "react-router"
import { toast } from "sonner"
import { getCommunityErrorKey } from "@/features/community/lib/communityErrors"
import { ErrorState } from "@/components/common/ErrorState"
import { LoadingState } from "@/components/common/LoadingState"
import { PageHeader } from "@/components/layout/PageHeader"
import { Button } from "@/components/ui/button"
import { Card, CardContent } from "@/components/ui/card"
import { useAuth } from "@/features/auth/hooks/useAuth"
import { CommentSection } from "@/features/community/components/CommentSection"
import { PostTranslation } from "@/features/community/components/PostTranslation"
import { useDeletePost, usePost } from "@/features/community/hooks/useCommunityQueries"

const dateFormat = new Intl.DateTimeFormat("ja-JP", {
  timeZone: "Asia/Tokyo",
  dateStyle: "medium",
  timeStyle: "short",
})

export default function PostDetailPage() {
  const { t } = useTranslation()
  const { postId } = useParams()
  const { user } = useAuth()
  const post = usePost(postId)
  const deletePost = useDeletePost(postId)
  const navigate = useNavigate()

  if (post.isPending) return <LoadingState />
  if (post.error) {
    return (
      <ErrorState
        message={t(getCommunityErrorKey(post.error))}
        onRetry={post.refetch}
        retrying={post.isFetching}
      />
    )
  }

  const { boardId, title, content, author, createdAt } = post.data
  const mine = String(user?.userId) === author.id
  
  async function remove() {
    if (!window.confirm(t("community.postDetail.deleteConfirm"))) return
    try {
      await deletePost.mutateAsync({ version: post.data.version, boardId })
      navigate(`/community/boards/${boardId}`, { replace: true })
    } catch (error) {
      toast.error(t(getCommunityErrorKey(error)))
    }
  }
  
  return (
    <div className="mx-auto max-w-3xl">
      <Link to={`/community/boards/${boardId}`} className="mb-2 inline-flex min-h-11 items-center gap-1 text-sm text-primary hover:underline">
        <ChevronLeft aria-hidden="true" className="size-4" />
        {t("community.postDetail.back")}
      </Link>
      <PageHeader
        title={title}
        description={`${author.displayName} · ${dateFormat.format(new Date(createdAt))}`}
        className="mb-6"
        actions={mine && (
          <div className="flex gap-2">
            <Button variant="outline" asChild>
              <Link to={`/community/posts/${postId}/edit`}>
                <PenLine aria-hidden="true" />
                {t("community.postDetail.edit")}
              </Link>
            </Button>
            <Button variant="destructive" onClick={remove} disabled={deletePost.isPending}>
              <Trash2 aria-hidden="true" />
              {deletePost.isPending ? t("community.postDetail.deleting") : t("community.postDetail.delete")}
            </Button>
          </div>
        )}
      />
      <Card>
        <CardContent className="whitespace-pre-wrap wrap-anywhere max-sm:px-4">
          {content}
        </CardContent>
      </Card>
      <PostTranslation key={post.data.version} postId={postId} sourceVersion={post.data.version} />
      <CommentSection postId={postId} />
    </div>
  )
}