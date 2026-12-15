import { LogOut } from "lucide-react"
import { useTranslation } from "react-i18next"
import { Button } from "@/components/ui/button"
import { useAuth } from "../hooks/useAuth"
import { requestLogout } from "../lib/logoutPresentation"

export function LogoutButton() {
  const { t } = useTranslation()
  const { signOut, status } = useAuth()
  const pending = status === "loggingOut"

  return (
    <Button
      type="button"
      variant="ghost"
      className="h-auto min-h-11 w-full justify-start gap-3 text-left whitespace-normal max-md:h-auto"
      disabled={pending}
      onClick={() => requestLogout(signOut)}
    >
      <LogOut aria-hidden="true" className="size-5" />
      <span className="min-w-0 wrap-anywhere">{t(pending ? "auth.loggingOut" : "auth.logout")}</span>
    </Button>
  )
}
