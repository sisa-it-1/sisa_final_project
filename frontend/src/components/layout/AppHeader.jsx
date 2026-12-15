import { LanguageSwitcher } from "@/components/common/LanguageSwitcher"
import { cn } from "@/lib/utils"
import { MobileNavigation } from "./MobileNavigation"

export function AppHeader({ brand, navigation }) {
  const hasMenu = navigation.length > 0

  return (
    <header className="flex min-h-16 flex-wrap items-center justify-between gap-2 border-b bg-card px-4 py-2 max-[375px]:justify-center sm:px-6 lg:px-8">
      <div className={cn("flex items-center gap-2", hasMenu && "lg:hidden")}>
        {hasMenu && <MobileNavigation navigation={navigation} />}
        {brand}
      </div>
      <LanguageSwitcher className="max-sm:[&_button]:px-2 lg:ml-auto" />
    </header>
  )
}
