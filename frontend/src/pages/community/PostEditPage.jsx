// COM-03 投稿の編集（作成と同じ PostForm を使う）
import { useState } from "react"
import { useTranslation } from "react-i18next"
import { useNavigate, useParams } from "react-router"
import { toast } from "sonner"
import { getCommunityErrorKey } from "@/features/community/lib/communityErrors"
import { ErrorState } from "@/components/common/ErrorState"
import { LoadingState } from "@/components/common/LoadingState"
import { PageHeader } from "@/components/layout/PageHeader"
import { Button } from "@/components/ui/button"
import { Card, CardContent } from "@/components/ui/card"
import { useAuth } from "@/features/auth/hooks/useAuth"
import { PostForm } from "@/features/community/components/PostForm"
import { usePost, useUpdatePost } from "@/features/community/hooks/useCommunityQueries"

// 別の投稿の編集画面に移ったときは、前の投稿の編集状態（内容・version・競合）を持ち越さない
export default function PostEditPage() {
  const { postId } = useParams()
  return <PostEditor key={postId} postId={postId} />
}

function PostEditor({ postId }) {
  const { t } = useTranslation()
  const navigate = useNavigate()
  const { user } = useAuth()
  const post = usePost(postId)
  const updatePost = useUpdatePost(postId)
  const detailPath = `/community/posts/${postId}`

  // 編集を始めたときの内容と version を固定する。
  // 編集中に再取得で新しい version が届いても、古い入力内容と組み合わせて送らないため
  const [base, setBase] = useState(null)
  const [conflict, setConflict] = useState(false)
  const [formKey, setFormKey] = useState(0)
  if (post.data && base === null) {
    setBase({ title: post.data.title, content: post.data.content, version: post.data.version })
  }

  async function save(values) {
    try {
      await updatePost.mutateAsync({ ...values, version: base.version })
      navigate(detailPath)
    } catch (error) {
      if (error?.code === "COM_STATE_CONFLICT") setConflict(true)
      throw error
    }
  }

  // 409 のあと、利用者が選んだときだけ最新の内容で編集をやり直す
  async function loadLatest() {
    const latest = await post.refetch()
    // 取り直しに失敗したら、入力中の内容と競合の表示はそのまま残す
    if (latest.isError || !latest.data) {
      toast.error(t(getCommunityErrorKey(latest.error)))
      return
    }
    setBase({ title: latest.data.title, content: latest.data.content, version: latest.data.version })
    setConflict(false)
    setFormKey(key => key + 1)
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
  if (base === null) return <LoadingState />

  return (
    <div className="mx-auto max-w-3xl">
      <PageHeader title={t("community.postForm.editTitle")} className="mb-6" />
      {conflict && (
        <div role="alert" className="mb-4 flex flex-wrap items-center justify-between gap-2 rounded-md border border-destructive/40 p-3 text-sm">
          <p>{t("community.errors.conflict")}</p>
          <Button variant="outline" size="sm" onClick={loadLatest} disabled={post.isFetching}>
            {t("community.postForm.loadLatest")}
          </Button>
        </div>
      )}
      <Card>
        <CardContent className="max-sm:px-4">
          <PostForm
            key={formKey}
            defaultValues={{ title: base.title, content: base.content }}
            onSave={save}
            cancelTo={detailPath}
          />
        </CardContent>
      </Card>
    </div>
  )
}