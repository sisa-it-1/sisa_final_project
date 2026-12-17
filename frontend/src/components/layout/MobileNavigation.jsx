import { useEffect, useRef, useState } from "react"
import { useTranslation } from "react-i18next"
import { useLocation } from "react-router"
import { Dialog } from "radix-ui"
import { Menu, X } from "lucide-react"
import { Button } from "@/components/ui/button"
import { LogoutButton } from "@/features/auth/components/LogoutButton"
import { AppNavigation } from "./AppNavigation"

// Keep this in sync with Tailwind's lg breakpoint.
const desktop = "(min-width: 64rem)"

export function MobileNavigation({ navigation }) {
  const { t } = useTranslation()
  const { key } = useLocation()
  const trigger = useRef(null)
  const [openedAt, setOpenedAt] = useState(null)
  const open = openedAt === key

  // Discard the previous entry so history navigation cannot reopen the drawer.
  if (openedAt !== null && !open) setOpenedAt(null)

  useEffect(() => {
    if (!open) return

    const media = window.matchMedia(desktop)
    function closeOnDesktop() {
      if (media.matches) setOpenedAt(null)
    }
    media.addEventListener("change", closeOnDesktop)
    return () => media.removeEventListener("change", closeOnDesktop)
  }, [open])

  function restoreFocus(event) {
    // After logout the destination owns focus, including on a breakpoint change.
    if (!trigger.current?.isConnected) {
      event.preventDefault()
      return
    }
    if (window.matchMedia(desktop).matches) {
      event.preventDefault()
      document.getElementById("main-content")?.focus({ preventScroll: true })
    }
  }

  return (
    <Dialog.Root open={open} onOpenChange={next => setOpenedAt(next ? key : null)}>
      <Dialog.Trigger asChild>
        <Button ref={trigger} type="button" variant="ghost" size="icon" className="size-11" aria-label={t("layout.openMenu")}>
          <Menu aria-hidden="true" className="size-5" />
        </Button>
      </Dialog.Trigger>
      <Dialog.Portal>
        <Dialog.Overlay className="fixed inset-0 z-40 bg-foreground/40" />
        <Dialog.Content
          aria-describedby={undefined}
          onCloseAutoFocus={restoreFocus}
          className="fixed inset-y-0 left-0 z-50 flex w-72 max-w-[90vw] flex-col bg-card shadow-lg"
        >
          <div className="flex min-h-16 items-center justify-between border-b px-4">
            <Dialog.Title className="text-lg font-semibold">{t("layout.menuTitle")}</Dialog.Title>
            <Dialog.Close asChild>
              <Button type="button" variant="ghost" size="icon" className="size-11" aria-label={t("layout.closeMenu")}>
                <X aria-hidden="true" className="size-5" />
              </Button>
            </Dialog.Close>
          </div>
          <div className="min-h-0 flex-1 overflow-y-auto overscroll-contain p-4">
            <AppNavigation navigation={navigation} onSelect={() => setOpenedAt(null)} />
          </div>
          <div className="shrink-0 border-t p-4">
            <LogoutButton />
          </div>
        </Dialog.Content>
      </Dialog.Portal>
    </Dialog.Root>
  )
}
