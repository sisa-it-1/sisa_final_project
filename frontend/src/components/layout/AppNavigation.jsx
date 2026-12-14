import { useTranslation } from "react-i18next"
import { NavLink } from "react-router"
import { cn } from "@/lib/utils"

export function AppNavigation({ navigation, onSelect }) {
  const { t } = useTranslation()

  return (
    <nav aria-label={t("layout.navigation")}>
      <ul className="space-y-1">
        {navigation.map(({ to, labelKey, icon: Icon, end }) => (
          <li key={to}>
            <NavLink
              to={to}
              end={end}
              onClick={onSelect}
              className={({ isActive }) => cn(
                "flex min-h-11 items-center gap-3 rounded-md px-3 py-2 text-sm wrap-anywhere",
                isActive
                  ? "bg-accent font-semibold text-accent-foreground"
                  : "text-muted-foreground hover:bg-muted hover:text-foreground"
              )}
            >
              {Icon && <Icon aria-hidden="true" className="size-5 shrink-0" />}
              {t(labelKey)}
            </NavLink>
          </li>
        ))}
      </ul>
    </nav>
  )
}
