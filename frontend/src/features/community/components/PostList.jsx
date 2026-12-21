import { MessageSquare } from "lucide-react"
import { useTranslation } from "react-i18next"
import { formatDateTime } from "@/lib/formatDateTime.js"
import { Link } from "react-router"

export function PostList({ posts }) {
  const { t, i18n } = useTranslation()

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
              <time dateTime={post.createdAt}>{formatDateTime(post.createdAt, i18n.resolvedLanguage, "Asia/Tokyo") ?? t("common.dateUnavailable")}</time>
            </span>
          </Link>
        </li>
      ))}
    </ul>
  )
}