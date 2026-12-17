import { CheckCircle, Mail } from "lucide-react"
import { useEffect, useRef, useState } from "react"
import { Link, useLocation, useNavigate } from "react-router"
import { useTranslation } from "react-i18next"
import { PageHeader } from "@/components/layout/PageHeader"
import { FieldError } from "@/components/common/FieldError"
import { Button } from "@/components/ui/button"
import { extractInvitationToken } from "../lib/invitationToken"
import { acceptMockInvitation } from "../mocks/invitationAcceptance"

const acceptanceErrorKeys = {
  ORG_INVITATION_INVALID: "organization.invitations.accept.errors.invalid",
  ORG_INVITATION_FORBIDDEN: "organization.invitations.accept.errors.forbidden",
  ORG_MEMBERSHIP_CONFLICT: "organization.invitations.accept.errors.conflict",
}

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

  const submitting = useRef(false)
  const [status, setStatus] = useState(token ? "idle" : "missing")
  const [errorKey, setErrorKey] = useState(null)

  function handleAccept() {
    if (!token || submitting.current || status !== "idle") {
      return
    }

    submitting.current = true
    setStatus("submitting")

    try {
      const result = acceptMockInvitation(token)

      if (result.ok) {
        setStatus("success")
      } else {
        setErrorKey(
          acceptanceErrorKeys[result.reason] ??
            "organization.invitations.accept.errors.failed",
        )

        setStatus("error")
      }
    } catch {
      setErrorKey("organization.invitations.accept.errors.failed")

      setStatus("error")
    } finally {
      submitting.current = false
    }
  }

  return (
    <div className="space-y-6">
      <PageHeader
        title={t("organization.invitations.accept.title")}
        description={t("organization.invitations.accept.description")}
      />

      <p className="text-sm text-muted-foreground">
        {t("organization.invitations.mockNotice")}
      </p>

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

            {(status === "idle" || status === "submitting") && (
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

            <Button asChild variant="outline" className="w-full">
              <Link to="/tenants/select">
                {t("organization.invitations.accept.selectTenant")}
              </Link>
            </Button>
          </>
        )}
      </section>
    </div>
  )
}
