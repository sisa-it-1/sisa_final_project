import { useTranslation } from "react-i18next"
import { Button } from "@/components/ui/button"

export function TaskPagination({ navigation, onPage, disabled = false }) {
  const { t } = useTranslation()
  if (!navigation) return null
  const { outOfRange, previous, next, recovery, displayPage, totalPages, totalElements } = navigation
  return (
    <nav className="flex flex-wrap items-center gap-3" aria-label={t("task.pagination.label")}>
      <span className="text-sm text-muted-foreground">{t("task.pagination.count", { count: totalElements })}</span>
      {outOfRange ? (
        <>
          <span role="status">{t("task.pagination.outOfRange")}</span>
          <Button type="button" variant="outline" disabled={disabled}
            onClick={() => onPage(recovery)}>{t("task.pagination.recover")}</Button>
        </>
      ) : totalPages > 1 ? (
        <>
          <Button type="button" variant="outline" disabled={disabled || previous === null}
            onClick={() => onPage(previous)}>{t("organization.pagination.previous")}</Button>
          <span role="status">{t("organization.pagination.position", { page: displayPage, total: totalPages })}</span>
          <Button type="button" variant="outline" disabled={disabled || next === null}
            onClick={() => onPage(next)}>{t("organization.pagination.next")}</Button>
        </>
      ) : null}
    </nav>
  )
}
