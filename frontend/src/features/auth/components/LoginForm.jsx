import { useEffect, useLayoutEffect, useRef } from "react"
import { useTranslation } from "react-i18next"
import { useBlocker } from "react-router"
import { useForm } from "react-hook-form"
import { zodResolver } from "@hookform/resolvers/zod"
import { getApiErrorKey } from "@/api/errorMessages"
import { FieldError } from "@/components/common/FieldError"
import { FormField } from "@/components/common/FormField"
import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import { useAuth } from "../hooks/useAuth"
import { setAuthValidationErrors } from "../lib/authFormErrors"
import { credentialsSchema } from "../schemas/credentialsSchema"
import { PasswordInput } from "./PasswordInput"

const serverFields = { email: "email", password: "password" }
const tokenErrors = ["AUTH_ACCESS_TOKEN_INVALID", "AUTH_ACCESS_TOKEN_VALIDATION_FAILED"]

function showLoginError(error, setError) {
  if (error.kind === "cancelled") return
  if (error.kind === "validation") {
    setAuthValidationErrors(error, setError, serverFields)
    return
  }

  let message = getApiErrorKey(error)
  if (error.status === 429 && error.retryAfterSeconds) {
    message = "signup.wait"
  } else if (error.kind === "confirmation" && !tokenErrors.includes(error.code)) {
    message = "login.confirmationFailed"
  } else if (error.kind === "invalidResponse") {
    message = "login.invalidResponse"
  } else if (error.kind === "busy") {
    message = "signup.busy"
  }
  setError("root.server", { type: "server", message, seconds: error.retryAfterSeconds })
}

export function LoginForm({ blocked, onBusy, onNavigate }) {
  const { t } = useTranslation()
  const { signIn, status } = useAuth()
  const active = useRef(null)
  const alert = useRef(null)
  const {
    register, handleSubmit, setError, clearErrors, formState: { errors, isSubmitting },
  } = useForm({
    resolver: zodResolver(credentialsSchema),
    defaultValues: { email: "", password: "" },
  })
  const busy = blocked || isSubmitting || status === "authenticating"
  const serverError = errors.root?.server

  // Navigation can start before React unmounts this form. Cancel even if
  // validation resolves in that gap, without blocking the transition.
  useBlocker(() => {
    active.current?.abort()
    onNavigate?.()
    return false
  })
  useLayoutEffect(() => () => active.current?.abort(), [])

  useEffect(() => {
    if (serverError && !errors.email && !errors.password) alert.current?.focus()
  }, [serverError, errors.email, errors.password])

  async function submit(event) {
    event.preventDefault()
    // Lock before the async resolver. The provider owns the request after validation.
    if (active.current || busy) return
    const controller = new AbortController()
    active.current = controller
    try {
      onBusy?.(true)
      await handleSubmit(async credentials => {
        if (controller.signal.aborted) return
        try {
          await signIn(credentials, controller.signal)
        } catch (error) {
          if (!controller.signal.aborted) showLoginError(error, setError)
        }
      })()
    } finally {
      if (active.current === controller) active.current = null
      onBusy?.(false)
    }
  }

  const fieldError = name => errors[name] && t(errors[name].message)

  return (
    <form
      noValidate
      onSubmit={submit}
      onChange={() => { if (serverError) clearErrors("root") }}
      className="grid gap-5 [&:lang(ko)]:break-keep"
    >
      <FormField required label={t("signup.email")} error={fieldError("email")}>
        {props => (
          <Input
            {...props}
            {...register("email")}
            inputMode="email"
            autoComplete="username"
            autoCapitalize="none"
            spellCheck={false}
            placeholder={t("signup.emailPlaceholder")}
            readOnly={busy}
            className="h-11"
          />
        )}
      </FormField>
      <FormField required label={t("signup.password")} error={fieldError("password")}>
        {props => (
          <PasswordInput
            {...props}
            {...register("password")}
            label={t("signup.password")}
            autoComplete="current-password"
            placeholder={t("signup.passwordPlaceholder")}
            readOnly={busy}
          />
        )}
      </FormField>
      {serverError && (
        <div ref={alert} tabIndex={-1} className="rounded-md">
          <FieldError message={t(serverError.message, { seconds: serverError.seconds })} />
        </div>
      )}
      <Button type="submit" className="h-11 w-full" disabled={busy}>
        <span role="status">{t(isSubmitting ? "login.submitting" : "login.submit")}</span>
      </Button>
    </form>
  )
}
