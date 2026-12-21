import { useEffect, useRef } from "react"
import { CircleAlert, LoaderCircle } from "lucide-react"
import { useTranslation } from "react-i18next"
import { AuthLayout } from "@/components/layout/AuthLayout"
import { Button } from "@/components/ui/button"
import { useAuth } from "../hooks/useAuth"

// Shown while login is unavailable. The recovery action appears only when the
// owner has verified that this exact uncertainty can be ended by a logout.
export function AuthBlockedState() {
  const { t } = useTranslation()
  const { notice, logoutNotice, recoverable, recovering, recoveryError, seconds, recoverSession } = useAuth()
  const failure = useRef(null)
  const canRecover = Boolean(recoverable && notice === "auth.uncertain")

  // Move focus after every settled failure, including a repeated identical reason.
  useEffect(() => {
    if (recoveryError && !recovering) failure.current?.focus()
  }, [recoveryError, recovering])

  return (
    <AuthLayout
      title={t(canRecover ? "auth.recovery.title" : "auth.blockedTitle")}
      description={
        <span className="[&:lang(ko)]:break-keep">{t(canRecover ? "auth.recovery.cause" : notice)}</span>
      }
    >
      <div className="grid gap-4 text-sm leading-6 [&:lang(ko)]:break-keep">
        {logoutNotice && (
          <p className="flex gap-2 rounded-md bg-warning/10 p-3 text-warning">
            <CircleAlert aria-hidden="true" className="mt-0.5 size-5 shrink-0" />
            <span className="min-w-0">{t(logoutNotice)}</span>
          </p>
        )}
        {canRecover ? (
          <>
            <p className="text-muted-foreground">{t("auth.recovery.state")}</p>
            <p>{t("auth.recovery.explain")}</p>
            {recoveryError && !recovering && (
              <p
                ref={failure}
                role="alert"
                tabIndex={-1}
                className="flex gap-2 rounded-md bg-destructive/10 p-3 text-destructive"
              >
                <CircleAlert aria-hidden="true" className="mt-0.5 size-5 shrink-0" />
                <span className="min-w-0">
                  {t("auth.recovery.failed")}
                  <span className="block">
                    {seconds ? t("auth.logoutWait", { seconds }) : t(recoveryError)}
                  </span>
                </span>
              </p>
            )}
            <p role="status" className="sr-only">{recovering ? t("auth.recovery.progress") : ""}</p>
            <Button
              type="button"
              className="min-h-11 w-full whitespace-normal"
              disabled={recovering}
              onClick={() => recoverSession().catch(() => {
                // The owner publishes the confirmed state and the failure message.
              })}
            >
              {recovering && <LoaderCircle aria-hidden="true" className="animate-spin motion-reduce:animate-none" />}
              {t(recovering ? "auth.recovery.progress" : "auth.recovery.action")}
            </Button>
          </>
        ) : (
          <p className="text-muted-foreground">{t("auth.recovery.unavailable")}</p>
        )}
      </div>
    </AuthLayout>
  )
}
