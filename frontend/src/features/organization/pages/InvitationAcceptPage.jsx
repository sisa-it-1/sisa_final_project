import { useQueryClient } from "@tanstack/react-query"
import { CheckCircle, Mail } from "lucide-react"
import { useEffect, useRef, useState } from "react"
import { Link, useLocation, useNavigate } from "react-router"
import { useTranslation } from "react-i18next"
import { protectedApi } from "@/api/protectedApi"
import { PageHeader } from "@/components/layout/PageHeader"
import { FieldError } from "@/components/common/FieldError"
import { LoadingState } from "@/components/common/LoadingState"
import { Button } from "@/components/ui/button"
import { LoginForm } from "@/features/auth/components/LoginForm"
import { useAuth } from "@/features/auth/hooks/useAuth"
import { acceptInvitation, invitationAcceptanceErrorKey } from "../api/acceptInvitation"
import { extractInvitationToken } from "../lib/invitationToken"

export default function InvitationAcceptPage() {
  const location = useLocation()
  const navigate = useNavigate()

  const [invitationLink, setInvitationLink] = useState(() => ({
    key: location.key,
    token: extractInvitationToken(location.hash),
  }))

  if (location.hash && location.key !== invitationLink.key) {
    setInvitationLink({
      key: location.key,
      token: extractInvitationToken(location.hash),
    })
  }

  useEffect(() => {
    if (!location.hash) return

    navigate(
      {
        pathname: location.pathname,
        search: location.search,
        hash: "",
      },
      {
        replace: true,
      },
    )
  }, [location.hash, location.pathname, location.search, navigate])

  return (
    <InvitationAcceptanceContent
      key={invitationLink.key}
      token={invitationLink.token}
    />
  )
}

function InvitationAcceptanceContent({ token }) {
  const { t } = useTranslation()
  const auth = useAuth()
  const { user } = auth
  const queryClient = useQueryClient()

  const inFlight = useRef(null)
  const [status, setStatus] = useState(token ? "idle" : "missing")
  const [errorKey, setErrorKey] = useState(null)

  useEffect(() => () => inFlight.current?.abort(), [])

  async function handleAccept() {
    if (!token || !user || inFlight.current || status !== "idle") {
      return
    }

    const request = new AbortController()
    inFlight.current = request
    setStatus("submitting")

    try {
      await acceptInvitation({
        protectedApi, queryClient, userId: user.userId, token, signal: request.signal,
      })
      if (!request.signal.aborted) setStatus("success")
    } catch (error) {
      if (!request.signal.aborted) {
        setErrorKey(invitationAcceptanceErrorKey(error))
        setStatus("error")
      }
    } finally {
      inFlight.current = null
    }
  }

  return (
    <div className="space-y-6">
      <PageHeader
        title={t("organization.invitations.accept.title")}
        description={t("organization.invitations.accept.description")}
      />

      <section className="mx-auto max-w-md space-y-5 rounded-xl border bg-card p-6 text-card-foreground">
        {status === "success" ? (
          <>
            <div className="flex justify-center">
              <div className="flex size-16 items-center justify-center rounded-full bg-primary/10 text-primary">
                <CheckCircle aria-hidden="true" className="size-8" />
              </div>
            </div>

            <div role="status" className="space-y-2 text-center">
              <h2 className="text-lg font-semibold">
                {t("organization.invitations.accept.successTitle")}
              </h2>

              <p className="text-sm text-muted-foreground">
                {t("organization.invitations.accept.successDescription")}
              </p>
            </div>

            <Button asChild className="w-full">
              <Link to="/tenants/select">
                {t("organization.invitations.accept.selectTenant")}
              </Link>
            </Button>
          </>
        ) : (
          <>
            <div className="flex justify-center">
              <div className="flex size-16 items-center justify-center rounded-full bg-primary/10 text-primary">
                <Mail aria-hidden="true" className="size-8" />
              </div>
            </div>

            {status === "missing" ? (
              <FieldError
                message={t("organization.invitations.accept.tokenMissing")}
              />
            ) : status === "error" ? (
              <FieldError message={t(errorKey)} />
            ) : (
              <p className="text-center text-sm text-muted-foreground">
                {t("organization.invitations.accept.notice")}
              </p>
            )}

            {token && !user && ["initializing", "refreshing", "loggingOut"].includes(auth.status) &&
              <LoadingState />}

            {token && !user && auth.status === "unavailable" &&
              <FieldError message={t(auth.notice ?? "auth.unavailable")} />}

            {token && !user && ["anonymous", "authenticating"].includes(auth.status) && (
              <>
                <p className="font-medium">{t("organization.invitations.accept.signIn")}</p>
                <LoginForm />
              </>
            )}

            {user && (status === "idle" || status === "submitting") && (
              <Button
                type="button"
                className="w-full"
                disabled={status === "submitting"}
                onClick={handleAccept}
              >
                {t(
                  status === "submitting"
                    ? "organization.invitations.accept.accepting"
                    : "organization.invitations.accept.button",
                )}
              </Button>
            )}

            {user && <Button asChild variant="outline" className="w-full">
              <Link to="/tenants/select">
                {t("organization.invitations.accept.selectTenant")}
              </Link>
            </Button>}
          </>
        )}
      </section>
    </div>
  )
}
