import { useEffect, useRef } from "react"
import { useTranslation } from "react-i18next"
import { useForm } from "react-hook-form"
import { zodResolver } from "@hookform/resolvers/zod"
import { getApiErrorKey } from "@/api/errorMessages"
import { normalizeApiError } from "@/api/errors"
import { FieldError } from "@/components/common/FieldError"
import { FormField } from "@/components/common/FormField"
import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import { signup } from "@/features/auth/api/authApi"
import { signupSchema } from "@/features/auth/schemas/signupSchema"
import { setServerErrors } from "@/lib/formErrors"
import { PasswordInput } from "./PasswordInput"

const serverFields = { displayName: "displayName", email: "email", password: "password" }

// Store translation keys so an existing error follows the current language.
function showSignupError(error, setError) {
  if (error.kind === "cancelled") return
  if (error.kind === "validation") {
    let focused = false
    setServerErrors(error, (name, issue) => {
      if (name === "root.server") {
        setError(name, issue)
      } else {
        setError(name, { ...issue, message: "validation.invalid" }, { shouldFocus: !focused })
        focused = true
      }
    }, serverFields, key => key)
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

export function SignupForm({ onSuccess }) {
  const { t } = useTranslation()
  const active = useRef(null)
  const {
    register, handleSubmit, reset, setError, formState: { errors, isSubmitting },
  } = useForm({
    resolver: zodResolver(signupSchema),
    defaultValues: { displayName: "", email: "", password: "", passwordConfirmation: "" },
  })

  useEffect(() => () => active.current?.abort(), [])

  async function submit(event) {
    event.preventDefault()
    // Lock before the resolver runs, including same-tick Enter and click events.
    if (active.current) return
    const controller = new AbortController()
    const { signal } = controller
    active.current = controller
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
      <Button type="submit" className="h-11 w-full" disabled={isSubmitting}>
        <span role="status">{t(isSubmitting ? "signup.submitting" : "signup.submit")}</span>
      </Button>
    </form>
  )
}
