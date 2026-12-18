import { MessageSquare } from "lucide-react"
import { useTranslation } from "react-i18next"
import { Link } from "react-router"

// 時刻は日本時間（JST）で表示する
const dateFormat = new Intl.DateTimeFormat("ja-JP", {
  timeZone: "Asia/Tokyo",
  year: "numeric",
  month: "2-digit",
  day: "2-digit",
  hour: "2-digit",
  minute: "2-digit",
})

export function PostList({ posts }) {
  const { t } = useTranslation()

  return (
    <ul className="divide-y rounded-lg border bg-card">
      {posts.map(post => (
        <li key={post.id}>
          <Link to={`/community/posts/${post.id}`} className="block px-4 py-3 hover:bg-muted">
            <span className="block font-medium wrap-anywhere">{post.title}</span>
            <span className="mt-1 flex flex-wrap items-center gap-x-3 gap-y-1 text-xs text-muted-foreground">
              <span>{post.author.displayName}</span>
              <span className="inline-flex items-center gap-1">
                <MessageSquare aria-hidden="true" className="size-3.5" />
                <span className="sr-only">{t("community.posts.commentCount")}</span>
                {post.commentCount}
              </span>
              <time dateTime={post.createdAt}>{dateFormat.format(new Date(post.createdAt))}</time>
            </span>
          </Link>
        </li>
      ))}
    </ul>
  )
}