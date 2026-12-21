import { useTranslateComment } from "../hooks/useCommunityQueries"
import { TranslatableContent } from "./TranslatableContent"

// コメントの本文と翻訳。原文と翻訳文を同じ場所で切り替える。失敗してもコメントの原文はそのまま表示する
export function CommentTranslation({ commentId, sourceVersion, content }) {
  const translate = useTranslateComment(commentId)
  return (
    <TranslatableContent
      compact
      translate={translate}
      target={{ idField: "commentId", id: commentId, sourceVersion }}
      original={<p className="whitespace-pre-wrap wrap-anywhere">{content}</p>}
      renderTranslation={result => (
        <p className="mt-1 whitespace-pre-wrap wrap-anywhere text-sm">{result.translatedContent}</p>
      )}
    />
  )
}
