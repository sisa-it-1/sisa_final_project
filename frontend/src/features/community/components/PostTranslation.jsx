import { Card, CardContent } from "@/components/ui/card"
import { useTranslatePost } from "../hooks/useCommunityQueries"
import { TranslatableContent } from "./TranslatableContent"

// COM-04 投稿の本文と翻訳。原文と翻訳文（タイトル・本文）を同じ場所で切り替える。失敗しても原文はそのまま表示する
export function PostTranslation({ postId, sourceVersion, content }) {
  const translate = useTranslatePost(postId)
  return (
    <TranslatableContent
      translate={translate}
      target={{ idField: "postId", id: postId, sourceVersion }}
      original={
        <Card>
          <CardContent className="whitespace-pre-wrap wrap-anywhere max-sm:px-4">{content}</CardContent>
        </Card>
      }
      renderTranslation={result => (
        <div className="px-6 pt-2 pb-4 max-sm:px-4">
          <p className="font-semibold wrap-anywhere">{result.translatedTitle}</p>
          <p className="mt-2 whitespace-pre-wrap wrap-anywhere">{result.translatedContent}</p>
        </div>
      )}
    />
  )
}
