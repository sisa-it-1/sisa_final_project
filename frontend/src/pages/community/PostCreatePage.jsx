// COM-03 投稿の作成
import { useTranslation } from "react-i18next"
import { useNavigate, useParams } from "react-router"
import { getCommunityErrorKey } from "@/features/community/lib/communityErrors"
import { ErrorState } from "@/components/common/ErrorState"
import { LoadingState } from "@/components/common/LoadingState"
import { PageHeader } from "@/components/layout/PageHeader"
import { Card, CardContent } from "@/components/ui/card"
import { PostForm } from "@/features/community/components/PostForm"
import { useBoard, useCreatePost } from "@/features/community/hooks/useCommunityQueries"

const emptyPost = { title: "", content: "" }

export default function PostCreatePage() {
  const { t } = useTranslation()
  const navigate = useNavigate()
  const { boardId } = useParams()
  const board = useBoard(boardId)
  const createPost = useCreatePost(boardId)
  const listPath = `/community/boards/${boardId}`

  async function save(values) {
    const post = await createPost.mutateAsync(values)
    navigate(`/community/posts/${post.id}`)
  }

  if (board.isPending) return <LoadingState />
  if (board.error) {
    return (
      <ErrorState
        message={t(getCommunityErrorKey(board.error))}
        onRetry={board.refetch}
        retrying={board.isFetching}
      />
    )
  }

  return (
    <div className="mx-auto max-w-3xl">
      <PageHeader
        title={t("community.postForm.createTitle")}
        description={board.data.name}
        className="mb-6"
      />
      <Card>
        <CardContent className="max-sm:px-4">
          <PostForm defaultValues={emptyPost} onSave={save} cancelTo={listPath} />
        </CardContent>
      </Card>
    </div>
  )
}