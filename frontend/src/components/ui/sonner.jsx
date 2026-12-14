import { useTranslation } from "react-i18next"
import { Toaster as Sonner } from "sonner"

export function Toaster() {
  const { t } = useTranslation()
  return <Sonner theme="light" richColors containerAriaLabel={t("common.notifications")} />
}
