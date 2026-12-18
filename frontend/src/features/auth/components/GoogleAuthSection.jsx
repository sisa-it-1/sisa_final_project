import { useLayoutEffect, useRef } from "react"
import { useTranslation } from "react-i18next"
import { FieldError } from "@/components/common/FieldError"
import { Button } from "@/components/ui/button"

export function GoogleAuthSection({ view, controls, snapshot, canAct, signup = false }) {
  const { t, i18n } = useTranslation()
  const button = useRef(null)
  const language = i18n.resolvedLanguage
  useLayoutEffect(() => {
    if (view?.ready && button.current) controls.render(snapshot, button.current, language)
  }, [controls, snapshot, view?.ready, language])

  if (!view) return null
  const { message, progress } = view
  const action = "min-h-11 w-full whitespace-normal"
  return (
    <div className="mt-5 grid min-w-0 gap-3 text-center text-sm leading-6 [&:lang(ko)]:break-keep">
      <div className="flex items-center gap-3 text-muted-foreground">
        <span className="flex-1 border-t" />
        {t("googleAuth.or")}
        <span className="flex-1 border-t" />
      </div>
      <div role="status" className="empty:hidden">
        {progress && t(progress)}
        {message?.key === "googleAuth.cancelled" && t(message.key)}
        {view.reload && <p>{t("googleAuth.reloadRequired")}</p>}
      </div>
      {message && message.key !== "googleAuth.cancelled" && (
        <FieldError message={message.seconds
          ? t(message.key) + " " + t("googleAuth.wait", { seconds: message.seconds })
          : t(message.key)} />
      )}
      {view.prepare && (
        <Button type="button" variant="outline" className={action} onClick={() => {
          if (canAct()) controls.prepare(snapshot)
        }}>
          {t(signup ? "googleAuth.signup" : "googleAuth.login")}
        </Button>
      )}
      {view.ready && <div data-google-button ref={button} className="min-w-0 overflow-x-auto" />}
      {view.cancel && (
        <Button type="button" variant="ghost" className={action} onClick={() => controls.cancel()}>
          {t("googleAuth.cancel")}
        </Button>
      )}
      {view.reload && (
        <Button type="button" variant="outline" className={action} onClick={() => {
          if (canAct()) window.location.reload()
        }}>
          {t("googleAuth.reload")}
        </Button>
      )}
    </div>
  )
}
