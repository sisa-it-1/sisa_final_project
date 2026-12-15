import { useEffect, useRef, useState } from "react"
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
import { resendVerificationSchema, verifyEmailSchema } from "@/features/auth/schemas/verifyEmailSchema"
import { PasswordInput } from "./PasswordInput"

const verifyResolver = zodResolver(verifyEmailSchema)
const resendResolver = zodResolver(resendVerificationSchema)
const credentials = { email: "email", password: "password" }
const verificationFields = { ...credentials, code: "code" }
const codeErrors = [
  "AUTH_VERIFICATION_CODE_INVALID",
  "AUTH_VERIFICATION_CODE_EXPIRED",
  "AUTH_VERIFICATION_ATTEMPTS_EXCEEDED",
]

function showError(error, action, setError) {
  if (error.kind === "cancelled") return
  const resending = action === "resend"
  if (error.kind === "validation") {
    setAuthValidationErrors(error, setError, resending ? credentials : verificationFields)
    return
  }

  let message = getApiErrorKey(error)
  if (!resending && codeErrors.includes(error.code)) {
    if (error.code === "AUTH_VERIFICATION_ATTEMPTS_EXCEEDED") {
      message = "verifyEmail.attemptsExceeded"
    }
    setError("code", { type: "server", message }, { shouldFocus: true })
    return
  }

  if (error.kind === "busy") {
    message = "signup.busy"
  } else if (
    error.status === 429 && error.code === "AUTH_RATE_LIMIT_EXCEEDED" && error.retryAfterSeconds
  ) {
    message = "signup.wait"
  } else if (
    ["network", "timeout", "invalidResponse", "unknown"].includes(error.kind) ||
    (error.status >= 500 && error.code !== "AUTH_RATE_LIMIT_UNAVAILABLE")
  ) {
    message = resending ? "verifyEmail.resendUncertain" : "verifyEmail.uncertain"
  }
  setError("root.server", {
    type: "server", message, seconds: error.retryAfterSeconds,
    unavailable: error.code === "AUTH_VERIFICATION_UNAVAILABLE",
  })
}

export function VerifyEmailForm({ onSuccess }) {
  const { t } = useTranslation()
  const { resendVerificationCode, verifyEmail } = useAuth()
  const active = useRef(null)
  const [pending, setPending] = useState(null)
  const [delivery, setDelivery] = useState(null)
  const {
    register, handleSubmit, setError, clearErrors, reset, resetField, setFocus, setValue,
    formState: { errors },
  } = useForm({
    defaultValues: { email: "", password: "", code: "" },
    resolver(values, context, options) {
      const resolve = active.current?.action === "resend" ? resendResolver : verifyResolver
      return resolve(values, context, options)
    },
  })

  useEffect(() => () => active.current?.controller.abort(), [])

  async function submit(action) {
    // Both actions share the same lock, including asynchronous validation.
    if (active.current) return
    const controller = new AbortController()
    const { signal } = controller
    active.current = { action, controller }
    setPending(action)
    setDelivery(null)
    try {
      await handleSubmit(async ({ email, password, code }) => {
        if (signal.aborted) return
        try {
          if (action === "resend") {
            const result = await resendVerificationCode({ email, password }, signal)
            if (signal.aborted) return
            resetField("code")
            setDelivery(result.verificationDeliveryStatus)
            setFocus("code")
          } else {
            await verifyEmail({ email, password, code }, signal)
            if (signal.aborted) return
            reset()
            onSuccess()
          }
        } catch (error) {
          if (!signal.aborted) showError(normalizeApiError(error), action, setError)
        }
      })()
    } finally {
      active.current = null
      if (!signal.aborted) setPending(null)
    }
  }

  function changeCredentials() {
    setDelivery(null)
    if (errors.root) clearErrors("root")
    for (const name of Object.keys(verificationFields)) {
      if (errors[name]?.type === "server") clearErrors(name)
    }
  }

  function pasteCode(event) {
    const text = event.clipboardData.getData("text/plain")
    if (busy || !/[\r\n]/.test(text)) return

    // Single-line inputs silently drop line breaks. Keep each break visible
    // as a space so a multiline paste cannot become a valid six-digit code.
    event.preventDefault()
    const { value, selectionStart, selectionEnd } = event.currentTarget
    const pasted = value.slice(0, selectionStart) +
      text.replace(/\r\n?|\n/g, " ") + value.slice(selectionEnd)
    setValue("code", pasted, { shouldDirty: true, shouldValidate: true })
  }

  const busy = pending !== null
  const serverError = errors.root?.server
  const fieldError = name => errors[name] && t(errors[name].message)

  return (
    <form
      noValidate
      onSubmit={event => {
        event.preventDefault()
        submit("verify")
      }}
      className="grid gap-5 [&:lang(ko)]:break-keep"
    >
      <FormField required label={t("signup.email")} error={fieldError("email")}>
        {props => (
          <Input
            {...props}
            {...register("email", { onChange: changeCredentials })}
            inputMode="email"
            autoComplete="email"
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
            {...register("password", { onChange: changeCredentials })}
            label={t("signup.password")}
            autoComplete="current-password"
            placeholder={t("signup.passwordPlaceholder")}
            readOnly={busy}
          />
        )}
      </FormField>
      <FormField
        required
        label={t("verifyEmail.code")}
        description={t("verifyEmail.codeHelp")}
        error={fieldError("code")}
      >
        {props => (
          <Input
            {...props}
            {...register("code")}
            onPaste={pasteCode}
            type="text"
            inputMode="numeric"
            autoComplete="one-time-code"
            autoCapitalize="none"
            spellCheck={false}
            placeholder={t("verifyEmail.codePlaceholder")}
            readOnly={busy}
            className="h-11 font-mono tracking-widest placeholder:font-sans placeholder:tracking-normal"
          />
        )}
      </FormField>
      {serverError && (
        <FieldError message={[
          serverError.unavailable && t("verifyEmail.unavailable"),
          t(serverError.message, { seconds: serverError.seconds }),
        ].filter(Boolean).join(" ")} />
      )}
      <Button type="submit" className="h-11 w-full" disabled={busy}>
        <span role="status">{t(pending === "verify" ? "verifyEmail.verifying" : "verifyEmail.submit")}</span>
      </Button>
      <div className="grid gap-3 border-t pt-5">
        <div className="grid gap-1">
          <h2 className="text-sm font-semibold">{t("verifyEmail.resendTitle")}</h2>
          <p className="text-sm leading-5 text-muted-foreground">{t("verifyEmail.resendHelp")}</p>
          <div role="status">
            {delivery && (
              <p className="mt-2 rounded-md bg-muted p-3 text-sm leading-5">
                {t(`verifyEmail.delivery.${delivery}`)}
              </p>
            )}
          </div>
        </div>
        <Button
          type="button"
          variant="outline"
          className="min-h-11 w-full whitespace-normal"
          disabled={busy}
          onClick={() => submit("resend")}
        >
          <span role="status">{t(pending === "resend" ? "verifyEmail.resending" : "verifyEmail.resend")}</span>
        </Button>
      </div>
    </form>
  )
}
