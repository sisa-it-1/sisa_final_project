import { AppNavigation } from "./AppNavigation"

export function AppSidebar({ brand, navigation }) {
  return (
    <aside className="sticky top-0 hidden h-dvh w-64 shrink-0 flex-col border-r bg-card lg:flex">
      <div className="flex min-h-16 items-center border-b px-6">{brand}</div>
      <div className="overflow-y-auto p-4">
        <AppNavigation navigation={navigation} />
      </div>
    </aside>
  )
}
