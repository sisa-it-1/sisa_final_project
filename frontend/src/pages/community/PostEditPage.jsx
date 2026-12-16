// COM-03 投稿の編集（作成と同じ PostForm を使う）
import { useTranslation } from "react-i18next"
import { useNavigate, useParams } from "react-router"
import { getCommunityErrorKey } from "@/features/community/lib/communityErrors"
import { ErrorState } from "@/components/common/ErrorState"
import { LoadingState } from "@/components/common/LoadingState"
import { PageHeader } from "@/components/layout/PageHeader"
import { Card, CardContent } from "@/components/ui/card"
import { useAuth } from "@/features/auth/hooks/useAuth"
import { PostForm } from "@/features/community/components/PostForm"
import { usePost, useUpdatePost } from "@/features/community/hooks/useCommunityQueries"

export default function PostEditPage() {
  const { t } = useTranslation()
  const navigate = useNavigate()
  const { postId } = useParams()
  const { user } = useAuth()
  const post = usePost(postId)
  const updatePost = useUpdatePost(postId)
  const detailPath = `/community/posts/${postId}`

  async function save(values) {
    await updatePost.mutateAsync({ ...values, version: post.data.version })
    navigate(detailPath)
  }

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
  if (String(user?.userId) !== post.data.author.id) {
        return <ErrorState message={t("community.errors.forbidden")} />
  }

  return (
    <div className="mx-auto max-w-3xl">
      <PageHeader title={t("community.postForm.editTitle")} className="mb-6" />
      <Card>
        <CardContent className="max-sm:px-4">
          <PostForm
            defaultValues={{ title: post.data.title, content: post.data.content }}
            onSave={save}
            cancelTo={detailPath}
          />
        </CardContent>
      </Card>
    </div>
  )
}