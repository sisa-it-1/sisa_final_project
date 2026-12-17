import { useLayoutEffect, useRef } from "react"
import { useBlocker } from "react-router"
import { useTranslation } from "react-i18next"
import { useForm } from "react-hook-form"
import { zodResolver } from "@hookform/resolvers/zod"
import { getApiErrorKey } from "@/api/errorMessages"
import { normalizeApiError } from "@/api/errors"
import { FieldError } from "@/components/common/FieldError"
import { FormField } from "@/components/common/FormField"
import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import { useAuth } from "../hooks/useAuth"
import { setAuthValidationErrors } from "@/features/auth/lib/authFormErrors"
import { signupSchema } from "@/features/auth/schemas/signupSchema"
import { PasswordInput } from "./PasswordInput"

const serverFields = { displayName: "displayName", email: "email", password: "password" }

// Store translation keys so an existing error follows the current language.
function showSignupError(error, setError) {
  if (error.kind === "cancelled") return
  if (error.kind === "validation") {
    setAuthValidationErrors(error, setError, serverFields)
    return
  }

  let message = getApiErrorKey(error)
  if (error.status === 409 && error.code === "AUTH_EMAIL_ALREADY_EXISTS") {
    setError("email", { type: "server", message }, { shouldFocus: true })
    return
  }

  if (error.kind === "busy") {
    message = "signup.busy"
  } else if (error.kind === "rateLimit" && error.retryAfterSeconds) {
    message = "signup.wait"
  } else if (
    ["network", "timeout", "invalidResponse", "unknown"].includes(error.kind) ||
    (error.status >= 500 && error.status !== 503)
  ) {
    message = "signup.uncertain"
  }
  setError("root.server", { type: "server", message, seconds: error.retryAfterSeconds })
}

export function SignupForm({ onSuccess, blocked, onBusy, onNavigate }) {
  const { t } = useTranslation()
  const { signup } = useAuth()
  const active = useRef(null)
  const {
    register, handleSubmit, reset, setError, formState: { errors, isSubmitting },
  } = useForm({
    resolver: zodResolver(signupSchema),
    defaultValues: { displayName: "", email: "", password: "", passwordConfirmation: "" },
  })

  // Match LoginForm: validation may complete before the route unmounts.
  useBlocker(() => {
    active.current?.abort()
    onNavigate()
    return false
  })
  useLayoutEffect(() => () => active.current?.abort(), [])

  async function submit(event) {
    event.preventDefault()
    // Lock before the resolver runs, including same-tick Enter and click events.
    if (blocked || active.current) return
    const controller = new AbortController()
    const { signal } = controller
    active.current = controller
    onBusy(true)
    try {
      await handleSubmit(async ({ email, password, displayName }) => {
        if (signal.aborted) return
        let result
        try {
          result = await signup({ email, password, displayName }, signal)
        } catch (error) {
          if (!signal.aborted) showSignupError(normalizeApiError(error), setError)
          return
        }
        if (signal.aborted) return
        reset()
        onSuccess(result.verificationDeliveryStatus)
      })()
    } finally {
      onBusy(false)
      active.current = null
    }
  }

  const serverError = errors.root?.server
  const fieldError = name => errors[name] && t(errors[name].message)

  return (
    <form noValidate onSubmit={submit} className="grid gap-5 [&:lang(ko)]:break-keep">
      <FormField required label={t("signup.displayName")} error={fieldError("displayName")}>
        {props => (
          <Input
            {...props}
            {...register("displayName")}
            autoComplete="nickname"
            placeholder={t("signup.namePlaceholder")}
            readOnly={isSubmitting}
            className="h-11"
          />
        )}
      </FormField>
      <FormField required label={t("signup.email")} error={fieldError("email")}>
        {props => (
          <Input
            {...props}
            {...register("email")}
            inputMode="email"
            autoComplete="email"
            autoCapitalize="none"
            spellCheck={false}
            placeholder={t("signup.emailPlaceholder")}
            readOnly={isSubmitting}
            className="h-11"
          />
        )}
      </FormField>
      <FormField
        required
        label={t("signup.password")}
        description={t("signup.passwordHelp")}
        error={fieldError("password")}
      >
        {props => (
          <PasswordInput
            {...props}
            {...register("password", { deps: "passwordConfirmation" })}
            label={t("signup.password")}
            autoComplete="new-password"
            placeholder={t("signup.passwordPlaceholder")}
            readOnly={isSubmitting}
          />
        )}
      </FormField>
      <FormField
        required
        label={t("signup.confirmation")}
        error={fieldError("passwordConfirmation")}
      >
        {props => (
          <PasswordInput
            {...props}
            {...register("passwordConfirmation")}
            label={t("signup.confirmation")}
            autoComplete="new-password"
            placeholder={t("signup.confirmPlaceholder")}
            readOnly={isSubmitting}
          />
        )}
      </FormField>
      {serverError && (
        <FieldError message={t(serverError.message, { seconds: serverError.seconds })} />
      )}
      <Button type="submit" className="h-11 w-full" disabled={blocked || isSubmitting}>
        <span role="status">{t(isSubmitting ? "signup.submitting" : "signup.submit")}</span>
      </Button>
    </form>
  )
}
