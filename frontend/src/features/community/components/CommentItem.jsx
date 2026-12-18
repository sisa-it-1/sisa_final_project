import { zodResolver } from "@hookform/resolvers/zod"
import { useState } from "react"
import { useForm } from "react-hook-form"
import { useTranslation } from "react-i18next"
import { toast } from "sonner"
import { getCommunityErrorKey } from "@/features/community/lib/communityErrors"
import { FormField } from "@/components/common/FormField"
import { Button } from "@/components/ui/button"
import { Textarea } from "@/components/ui/textarea"
import { useAuth } from "@/features/auth/hooks/useAuth"
import { setCommunityServerErrors } from "@/features/community/lib/communityErrors"
import { useDeleteComment, useUpdateComment } from "../hooks/useCommunityQueries"
import { COMMENT_MAX, commentSchema } from "../schemas/commentSchema"
import { CommentTranslation } from "./CommentTranslation"

// 時刻は日本時間（JST）で表示する
const dateFormat = new Intl.DateTimeFormat("ja-JP", {
  timeZone: "Asia/Tokyo",
  dateStyle: "medium",
  timeStyle: "short",
})

// コメント1件。自分のコメントだけ編集・削除できる
export function CommentItem({ comment, postId }) {
  const { t } = useTranslation()
  const { user } = useAuth()
  const [editing, setEditing] = useState(false)
  // 編集を始めたときの version。編集中に一覧が再取得されても変えない
  const [editVersion, setEditVersion] = useState(comment.version)
  const [conflict, setConflict] = useState(false)
  const updateComment = useUpdateComment(postId)
  const deleteComment = useDeleteComment(postId)
  const mine = String(user?.userId) === comment.author.id

  const { register, handleSubmit, reset, setError, formState: { errors, isSubmitting } } =
    useForm({ resolver: zodResolver(commentSchema), defaultValues: { content: comment.content } })

  function startEdit() {
    reset({ content: comment.content })
    setEditVersion(comment.version)
    setConflict(false)
    setEditing(true)
  }

  async function save(values) {
    try {
      await updateComment.mutateAsync({
        commentId: comment.id,
        content: values.content,
        version: editVersion,
      })
      setEditing(false)
    } catch (error) {
      if (error?.code === "COM_STATE_CONFLICT") setConflict(true)
      setCommunityServerErrors(error, setError, { content: "content" }, t)
    }
  }

  async function remove() {
    if (!window.confirm(t("community.comments.deleteConfirm"))) return
    try {
      await deleteComment.mutateAsync({ commentId: comment.id, version: comment.version })
    } catch (error) {
      toast.error(t(getCommunityErrorKey(error)))
    }
  }

  const contentError = errors.content && { message: t(errors.content.message, { max: COMMENT_MAX }) }

  return (
    <li className="py-3">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <p className="text-xs text-muted-foreground">
          {comment.author.displayName} · {dateFormat.format(new Date(comment.createdAt))}
        </p>
        {mine && !editing && (
          <div className="flex gap-1">
            <Button variant="ghost" size="sm" onClick={startEdit}>
              {t("community.comments.edit")}
            </Button>
            <Button variant="ghost" size="sm" onClick={remove} disabled={deleteComment.isPending}>
              {t("community.comments.delete")}
            </Button>
          </div>
        )}
      </div>
      {editing ? (
        <form noValidate onSubmit={event => handleSubmit(save)(event)} className="mt-2 grid gap-2">
          <FormField label={t("community.comments.label")} error={contentError}>
            {props => <Textarea rows={3} {...register("content")} {...props} />}
          </FormField>
          {errors.root?.server?.message && (
            <p role="alert" className="text-sm text-destructive">{errors.root.server.message}</p>
          )}
          {conflict && (
            <div>
              <Button type="button" variant="outline" size="sm" onClick={startEdit}>
                {t("community.comments.loadLatest")}
              </Button>
            </div>
          )}
          <div className="flex justify-end gap-2">
            <Button type="button" variant="outline" size="sm" onClick={() => setEditing(false)}>
              {t("community.comments.cancel")}
            </Button>
            <Button type="submit" size="sm" disabled={isSubmitting}>
              {t("community.comments.save")}
            </Button>
          </div>
        </form>
      ) : (
        <>
          <p className="mt-1 whitespace-pre-wrap wrap-anywhere">{comment.content}</p>
          <CommentTranslation key={comment.version} commentId={comment.id} sourceVersion={comment.version} />
        </>
      )}
    </li>
  )
}