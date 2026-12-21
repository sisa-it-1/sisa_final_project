import { useRef } from "react"
import { useTranslation } from "react-i18next"
import { useForm, useWatch } from "react-hook-form"
import { zodResolver } from "@hookform/resolvers/zod"
import { FormField } from "@/components/common/FormField"
import { FieldError } from "@/components/common/FieldError"
import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import { invitationSchema } from "../schemas/invitationSchema"
import { nativeSelectClassName } from "@/components/ui/nativeSelect"

const invitationErrorKeys = {
  DUPLICATE_PENDING: "organization.invitations.form.errors.duplicate",
  BRANCH_NOT_FOUND: "organization.invitations.form.errors.branchNotFound",
}

// 招待の入力。招待できる権限・店舗の最終的な判定はサーバーが行う
// branches は招待先として選べる店舗（有効な店舗）。defaultBranchId は最初から選んでおく店舗（なければ ""）
// branchNotice は店舗の案内（"single" | "none" | "managerOnly" | null）
export default function InvitationForm({
  branches,
  onSubmit,
  onCancel,
  staffOnly = false,
  disabled = false,
  defaultBranchId = "",
  branchNotice = null,
}) {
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
      branchId: defaultBranchId,
      branchRole: staffOnly ? "STAFF" : "",
    },
  })

  const tenantRole = useWatch({
    control,
    name: "tenantRole",
  })

  const branchRole = useWatch({
    control,
    name: "branchRole",
  })

  const activeBranches = branches.filter(branch => branch.status === "ACTIVE")
  // 店舗に所属させる招待（MEMBER）で選べる店舗がないときは、発行できない
  const noBranch = tenantRole === "MEMBER" && activeBranches.length === 0

  const fieldError = name => errors[name] && t(errors[name].message)

  async function submit(event) {
    event.preventDefault()

    if (submitting.current || disabled || noBranch) return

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

  const selectClassName = nativeSelectClassName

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

      <p className="-mt-3 text-sm text-muted-foreground">
        {t(`organization.invitations.form.roleHelp.tenant.${tenantRole === "HQ_ADMIN" ? "HQ_ADMIN" : "MEMBER"}`)}
      </p>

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

          {branchNotice && (
            <p
              role={branchNotice === "none" ? "alert" : undefined}
              className={`-mt-3 text-sm ${branchNotice === "none" ? "text-destructive" : "text-muted-foreground"}`}
            >
              {t(`organization.invitations.form.branchNotice.${branchNotice}`)}
            </p>
          )}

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

          <p className="-mt-3 text-sm text-muted-foreground">
            {staffOnly
              ? t("organization.invitations.form.roleHelp.staffOnly")
              : t(`organization.invitations.form.roleHelp.branch.${branchRole || "none"}`)}
          </p>
        </>
      )}

      <p className="text-sm text-muted-foreground">
        {t("organization.invitations.form.ttlNotice")}
      </p>

      {errors.root?.server && (
        <FieldError message={t(errors.root.server.message)} />
      )}

      <div className="flex flex-wrap gap-3">
        <Button type="submit" disabled={isSubmitting || disabled || noBranch} aria-busy={isSubmitting}>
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
