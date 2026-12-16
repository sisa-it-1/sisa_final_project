import { Building2, ChevronRight, Store } from "lucide-react"
import { useTranslation } from "react-i18next"
import { Link } from "react-router"

export function BoardList({ boards }) {
  const { t } = useTranslation()

  return (
    <ul className="divide-y rounded-lg border bg-card">
      {boards.map(board => {
        const tenantBoard = board.scope === "TENANT"
        const Icon = tenantBoard ? Building2 : Store
        return (
          <li key={board.id}>
            <Link
              to={`/community/boards/${board.id}`}
              className="flex min-h-14 items-center gap-3 px-4 py-3 hover:bg-muted"
            >
              <Icon aria-hidden="true" className="size-5 shrink-0 text-primary" />
              <span className="min-w-0 flex-1">
                <span className="block font-medium wrap-anywhere">{board.name}</span>
                <span className="text-xs text-muted-foreground">
                  {t(tenantBoard ? "community.board.tenant" : "community.board.branch")}
                </span>
              </span>
              <ChevronRight aria-hidden="true" className="size-4 shrink-0 text-muted-foreground" />
            </Link>
          </li>
        )
      })}
    </ul>
  )
}