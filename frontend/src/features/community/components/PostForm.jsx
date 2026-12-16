import { useEffect, useRef } from "react"
import { useTranslation } from "react-i18next"
import { Link, useBlocker } from "react-router"
import { useForm } from "react-hook-form"
import { zodResolver } from "@hookform/resolvers/zod"
import { z } from "zod"
import { FieldError } from "@/components/common/FieldError"
import { FormField } from "@/components/common/FormField"
import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import { Textarea } from "@/components/ui/textarea"
import { setCommunityServerErrors } from "@/features/community/lib/communityErrors"

const TITLE_MAX = 200
const CONTENT_MAX = 10000

// エラーには翻訳キーだけを入れ、表示するときに今の言語で翻訳する
const schema = z.object({
  title: z.string().trim()
    .min(1, { error: "validation.required" })
    .max(TITLE_MAX, { error: "validation.maxLength" }),
  content: z.string().trim()
    .min(1, { error: "validation.required" })
    .max(CONTENT_MAX, { error: "validation.maxLength" }),
})

// 投稿の作成・編集で共通の入力フォーム
export function PostForm({ defaultValues, onSave, cancelTo }) {
  const { t } = useTranslation()
  const saved = useRef(false)

  const { register, handleSubmit, setError, formState: { errors, isSubmitting, isDirty } } =
    useForm({ resolver: zodResolver(schema), defaultValues })

  // 保存していない内容があるときは、画面を離れる前に確認する
  useBlocker(({ currentLocation, nextLocation }) =>
    isDirty
    && !saved.current
    && currentLocation.pathname !== nextLocation.pathname
    && !window.confirm(t("community.postForm.leaveConfirm"))
  )
  useEffect(() => {
    if (!isDirty) return
    const warn = event => {
      if (!saved.current) event.preventDefault()
    }
    window.addEventListener("beforeunload", warn)
    return () => window.removeEventListener("beforeunload", warn)
  }, [isDirty])

  async function submit(values) {
    try {
      saved.current = true
      await onSave(values)
    } catch (error) {
      saved.current = false
      setCommunityServerErrors(error, setError, { title: "title", content: "content" }, t)
    }
  }

  function translated(error, max) {
    return error && { message: t(error.message, { max }) }
  }

  return (
    <form noValidate onSubmit={event => handleSubmit(submit)(event)} className="grid gap-6">
      <FormField label={t("community.postForm.title")} required error={translated(errors.title, TITLE_MAX)}>
        {props => <Input {...register("title")} {...props} />}
      </FormField>
      <FormField label={t("community.postForm.content")} required error={translated(errors.content, CONTENT_MAX)}>
        {props => <Textarea rows={10} {...register("content")} {...props} />}
      </FormField>
      <FieldError message={errors.root?.server?.message} />
      <div className="flex flex-wrap justify-end gap-2">
        <Button variant="outline" asChild>
          <Link to={cancelTo}>{t("community.postForm.cancel")}</Link>
        </Button>
        <Button type="submit" disabled={isSubmitting}>
          {isSubmitting ? t("community.postForm.saving") : t("community.postForm.save")}
        </Button>
      </div>
    </form>
  )
}