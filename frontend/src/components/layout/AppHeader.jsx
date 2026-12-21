import { LanguageSwitcher } from "@/components/common/LanguageSwitcher"
import { CurrentContextBar, CurrentUserName } from "@/features/organization/components/CurrentContextBar"
import { cn } from "@/lib/utils"
import { MobileNavigation } from "./MobileNavigation"

export function AppHeader({ brand, navigation, context }) {
  const hasMenu = navigation.length > 0

  return (
    <header className="flex min-h-16 flex-wrap items-center justify-between gap-x-4 gap-y-2 border-b bg-card px-4 py-2 sm:px-6 lg:flex-nowrap lg:px-8">
      <div className={cn("flex items-center gap-2", hasMenu && "lg:hidden")}>
        {hasMenu && <MobileNavigation navigation={navigation} />}
        {brand}
      </div>
      {context && <CurrentContextBar context={context} className="order-last basis-full lg:order-none lg:basis-auto lg:flex-1" />}
      <div className="flex min-w-0 items-center gap-3 lg:ml-auto">
        {context && <CurrentUserName name={context.userName} className="max-w-48 max-sm:hidden" />}
        <LanguageSwitcher className="max-sm:[&_button]:px-2" />
      </div>
    </header>
  )
}
