import { z } from "zod"

export const COMMENT_MAX = 2000

// コメントの作成・修正で共通の検証。エラーには翻訳キーだけを入れる
export const commentSchema = z.object({
  content: z.string().trim()
    .min(1, { error: "validation.required" })
    .max(COMMENT_MAX, { error: "validation.maxLength" }),
})