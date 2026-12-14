import { useId } from "react"
import { useTranslation } from "react-i18next"
import { Label } from "@/components/ui/label"
import { FieldError } from "./FieldError"

export function FormField({ id, label, required, description, error, children }) {
  const { t } = useTranslation()
  const generatedId = useId()
  const inputId = id ?? generatedId
  const message = typeof error === "string" ? error.trim() : error?.message
  const invalid = typeof error === "string" ? !!message : !!error
  const descriptionId = description ? `${inputId}-description` : undefined
  const errorId = invalid ? `${inputId}-error` : undefined

  return (
    <div className="grid min-w-0 gap-2 wrap-anywhere">
      <Label htmlFor={inputId}>
        {label}
        {required && (
          <span aria-hidden="true" className="text-xs text-destructive">
            {t("common.required")}
          </span>
        )}
      </Label>
      {children({
        id: inputId,
        required,
        "aria-invalid": invalid,
        "aria-describedby": [descriptionId, errorId].filter(Boolean).join(" ") || undefined,
      })}
      {description && (
        <p id={descriptionId} className="text-sm text-muted-foreground">{description}</p>
      )}
      {invalid && (
        <FieldError
          id={errorId}
          message={typeof message === "string" && message.trim() && !(error instanceof Error)
            ? message
            : t("validation.invalid")}
        />
      )}
    </div>
  )
}
