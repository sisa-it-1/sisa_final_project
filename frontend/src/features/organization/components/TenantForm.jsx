import { useRef } from "react"
import { useTranslation } from "react-i18next"
import { useForm } from "react-hook-form"
import { zodResolver } from "@hookform/resolvers/zod"
import { FormField } from "@/components/common/FormField"
import { FieldError } from "@/components/common/FieldError"
import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import { tenantSchema } from "../schemas/tenantSchema"

const tenantErrorKeys = {
  FORBIDDEN: "organization.tenants.form.errors.forbidden",
  TENANT_NOT_FOUND: "organization.tenants.form.errors.notFound",
}

export default function TenantForm({
  initialName = "",
  mode = "create",
  onSubmit,
  onCancel,
}) {
  const { t } = useTranslation()
  const submitting = useRef(false)

  const {
    register,
    handleSubmit,
    setError,
    formState: { errors, isSubmitting },
  } = useForm({
    resolver: zodResolver(tenantSchema),
    defaultValues: {
      name: initialName,
    },
  })

  async function submit(event) {
    event.preventDefault()

    if (submitting.current) return

    submitting.current = true

    try {
      await handleSubmit(async values => {
        try {
          const result = await onSubmit(values)

          if (!result.ok) {
            setError("root.server", {
              type: "server",
              message:
                result.errorKey ??
                tenantErrorKeys[result.reason] ??
                "organization.tenants.form.failed",
            })
          }
        } catch {
          setError("root.server", {
            type: "server",
            message: "organization.tenants.form.failed",
          })
        }
      })()
    } finally {
      submitting.current = false
    }
  }

  const submitLabel =
    mode === "edit"
      ? "organization.tenants.form.editSubmit"
      : "organization.tenants.form.createSubmit"

  return (
    <form noValidate onSubmit={submit} className="grid gap-5">
      <FormField
        required
        label={t("organization.tenants.form.name")}
        description={t("organization.tenants.form.nameHelp")}
        error={errors.name && t(errors.name.message)}
      >
        {props => (
          <Input
            {...props}
            {...register("name")}
            placeholder={t("organization.tenants.form.namePlaceholder")}
            autoComplete="organization"
            readOnly={isSubmitting}
            className="h-11"
          />
        )}
      </FormField>

      {errors.root?.server && (
        <FieldError message={t(errors.root.server.message)} />
      )}

      <div className="flex flex-wrap gap-3">
        <Button type="submit" disabled={isSubmitting}>
          {t(
            isSubmitting ? "organization.tenants.form.submitting" : submitLabel,
          )}
        </Button>

        <Button
          type="button"
          variant="outline"
          onClick={onCancel}
          disabled={isSubmitting}
        >
          {t("organization.tenants.form.cancel")}
        </Button>
      </div>
    </form>
  )
}
