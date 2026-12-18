import { useRef } from "react"
import { useTranslation } from "react-i18next"
import { useForm, useWatch } from "react-hook-form"
import { zodResolver } from "@hookform/resolvers/zod"
import { FormField } from "@/components/common/FormField"
import { FieldError } from "@/components/common/FieldError"
import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import { invitationSchema } from "../schemas/invitationSchema"

const invitationErrorKeys = {
  DUPLICATE_PENDING: "organization.invitations.form.errors.duplicate",
  BRANCH_NOT_FOUND: "organization.invitations.form.errors.branchNotFound",
}

export default function InvitationForm({ branches, onSubmit, onCancel, staffOnly = false, disabled = false }) {
  const { t } = useTranslation()
  const submitting = useRef(false)

  const {
    register,
    control,
    handleSubmit,
    setError,
    formState: { errors, isSubmitting },
  } = useForm({
    resolver: zodResolver(invitationSchema),
    defaultValues: {
      email: "",
      tenantRole: "MEMBER",
      branchId: "",
      branchRole: staffOnly ? "STAFF" : "",
    },
  })

  const tenantRole = useWatch({
    control,
    name: "tenantRole",
  })

  const activeBranches = branches.filter(branch => branch.status === "ACTIVE")

  const fieldError = name => errors[name] && t(errors[name].message)

  async function submit(event) {
    event.preventDefault()

    if (submitting.current || disabled) return

    submitting.current = true

    try {
      await handleSubmit(async values => {
        try {
          const result = await onSubmit(values)

          if (!result.ok) {
            setError("root.server", {
              type: "server",
              message:
                result.errorKey ?? invitationErrorKeys[result.reason] ??
                "organization.invitations.form.failed",
            })
          }
        } catch {
          setError("root.server", {
            type: "server",
            message: "organization.invitations.form.failed",
          })
        }
      })()
    } finally {
      submitting.current = false
    }
  }

  const selectClassName =
    "h-11 w-full rounded-md border bg-background px-3 text-sm"

  return (
    <form noValidate onSubmit={submit} className="grid gap-5">
      <FormField
        required
        label={t("organization.invitations.form.email")}
        error={fieldError("email")}
      >
        {props => (
          <Input
            {...props}
            {...register("email")}
            type="email"
            autoComplete="email"
            placeholder={t("organization.invitations.form.emailPlaceholder")}
            readOnly={isSubmitting}
            className="h-11"
          />
        )}
      </FormField>

      <FormField
        required
        label={t("organization.invitations.form.tenantRole")}
        error={fieldError("tenantRole")}
      >
        {props => (
          <select
            {...props}
            {...register("tenantRole")}
            disabled={isSubmitting}
            className={selectClassName}
          >
            <option value="MEMBER">
              {t("organization.members.tenantRole.MEMBER")}
            </option>

            {!staffOnly && <option value="HQ_ADMIN">
              {t("organization.members.tenantRole.HQ_ADMIN")}
            </option>}
          </select>
        )}
      </FormField>

      {tenantRole === "MEMBER" && (
        <>
          <FormField
            required
            label={t("organization.invitations.form.branch")}
            error={fieldError("branchId")}
          >
            {props => (
              <select
                {...props}
                {...register("branchId")}
                disabled={isSubmitting}
                className={selectClassName}
              >
                <option value="">
                  {t("organization.invitations.form.branchPlaceholder")}
                </option>

                {activeBranches.map(branch => (
                  <option key={branch.id} value={branch.id}>
                    {branch.name}
                  </option>
                ))}
              </select>
            )}
          </FormField>

          <FormField
            required
            label={t("organization.invitations.form.branchRole")}
            error={fieldError("branchRole")}
          >
            {props => (
              <select
                {...props}
                {...register("branchRole")}
                disabled={isSubmitting}
                className={selectClassName}
              >
                <option value="">
                  {t("organization.invitations.form.branchRolePlaceholder")}
                </option>

                <option value="STAFF">
                  {t("organization.members.branchRole.STAFF")}
                </option>

                {!staffOnly && <option value="MANAGER">
                  {t("organization.members.branchRole.MANAGER")}
                </option>}
              </select>
            )}
          </FormField>
        </>
      )}

      <p className="text-sm text-muted-foreground">
        {t("organization.invitations.form.ttlNotice")}
      </p>

      {errors.root?.server && (
        <FieldError message={t(errors.root.server.message)} />
      )}

      <div className="flex flex-wrap gap-3">
        <Button type="submit" disabled={isSubmitting || disabled}>
          {t(
            isSubmitting
              ? "organization.invitations.form.submitting"
              : "organization.invitations.form.submit",
          )}
        </Button>

        <Button
          type="button"
          variant="outline"
          onClick={onCancel}
          disabled={isSubmitting}
        >
          {t("organization.invitations.form.cancel")}
        </Button>
      </div>
    </form>
  )
}
