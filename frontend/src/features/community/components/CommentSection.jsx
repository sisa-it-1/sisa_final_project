import { zodResolver } from "@hookform/resolvers/zod"
import { useForm } from "react-hook-form"
import { useTranslation } from "react-i18next"
import { z } from "zod"
import { getApiErrorKey } from "@/api/errorMessages"
import { ErrorState } from "@/components/common/ErrorState"
import { FormField } from "@/components/common/FormField"
import { LoadingState } from "@/components/common/LoadingState"
import { Button } from "@/components/ui/button"
import { Textarea } from "@/components/ui/textarea"
import { setServerErrors } from "@/lib/formErrors"
import { useComments, useCreateComment } from "../hooks/useCommunityQueries"

const CONTENT_MAX = 2000

const schema = z.object({
  content: z.string().trim()
    .min(1, { error: "validation.required" })
    .max(CONTENT_MAX, { error: "validation.maxLength" }),
})

// 時刻は日本時間（JST）で表示する
const dateFormat = new Intl.DateTimeFormat("ja-JP", {
  timeZone: "Asia/Tokyo",
  dateStyle: "medium",
  timeStyle: "short",
})

// COM-04 のコメント一覧と入力欄
export function CommentSection({ postId }) {
  const { t } = useTranslation()
  const comments = useComments(postId)
  const createComment = useCreateComment(postId)

  const { register, handleSubmit, reset, setError, formState: { errors, isSubmitting } } =
    useForm({ resolver: zodResolver(schema), defaultValues: { content: "" } })

  async function submit(values) {
    try {
      await createComment.mutateAsync(values.content)
      reset()
    } catch (error) {
      setServerErrors(error, setError, { content: "content" }, t)
    }
  }

  const contentError = errors.content && { message: t(errors.content.message, { max: CONTENT_MAX }) }

  let list
  if (comments.isPending) {
    list = <LoadingState />
  } else if (comments.error) {
    list = (
      <ErrorState
        message={t(getApiErrorKey(comments.error))}
        onRetry={comments.refetch}
        retrying={comments.isFetching}
      />
    )
  } else if (comments.data.items.length === 0) {
    list = <p className="py-4 text-sm text-muted-foreground">{t("community.comments.empty")}</p>
  } else {
    list = (
      <ul className="divide-y">
        {comments.data.items.map(comment => (
          <li key={comment.id} className="py-3">
            <p className="text-xs text-muted-foreground">
              {comment.author.displayName} · {dateFormat.format(new Date(comment.createdAt))}
            </p>
            <p className="mt-1 whitespace-pre-wrap wrap-anywhere">{comment.content}</p>
          </li>
        ))}
      </ul>
    )
  }

  return (
    <section className="mt-8">
      <h2 className="mb-2 text-lg font-semibold">
        {t("community.comments.title")}
        {comments.data && ` (${comments.data.totalElements})`}
      </h2>
      {list}
      <form noValidate onSubmit={event => handleSubmit(submit)(event)} className="mt-4 grid gap-2">
        <FormField label={t("community.comments.label")} error={contentError}>
          {props => <Textarea rows={3} {...register("content")} {...props} />}
        </FormField>
        <FieldErrorRoot message={errors.root?.server?.message} />
        <div className="flex justify-end">
          <Button type="submit" disabled={isSubmitting}>
            {isSubmitting ? t("community.comments.submitting") : t("community.comments.submit")}
          </Button>
        </div>
      </form>
    </section>
  )
}

function FieldErrorRoot({ message }) {
  if (!message) return null
  return <p role="alert" className="text-sm text-destructive">{message}</p>
}