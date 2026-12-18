import { useRef } from "react";
import { useTranslation } from "react-i18next";
import { useForm } from "react-hook-form";
import { zodResolver } from "@hookform/resolvers/zod";
import { FormField } from "@/components/common/FormField";
import { FieldError } from "@/components/common/FieldError";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Textarea } from "@/components/ui/textarea";
import { branchSchema } from "../schemas/branchSchema";

export function BranchForm({ initialValues, submitLabel, onSubmit, onCancel, unconfirmed = false }) {
  const { t } = useTranslation();
  const submitting = useRef(false);

  const {
    register,
    handleSubmit,
    setError,
    formState: { errors, isSubmitting },
  } = useForm({
    resolver: zodResolver(branchSchema),
    defaultValues: {
      name: initialValues?.name ?? "",
      address: initialValues?.address ?? "",
    },
  });

  async function submit(event) {
    event.preventDefault();

    if (submitting.current || unconfirmed) return;

    submitting.current = true;

    try {
      await handleSubmit(async (values) => {
        try {
          const result = await onSubmit(values);
          if (result?.errorKey) setError("root.server", { type: "server", message: result.errorKey });
        } catch {
          setError("root.server", {
            type: "server",
            message: "common.error.description",
          });
        }
      })();
    } finally {
      submitting.current = false;
    }
  }

  const fieldError = (name) => errors[name] && t(errors[name].message);

  return (
    <form noValidate onSubmit={submit} className="grid gap-5">
      <FormField
        required
        label={t("organization.branches.form.name")}
        error={fieldError("name")}
      >
        {(props) => (
          <Input
            {...props}
            {...register("name")}
            placeholder={t("organization.branches.form.namePlaceholder")}
            readOnly={isSubmitting}
            className="h-11"
          />
        )}
      </FormField>

      <FormField
        label={t("organization.branches.form.address")}
        error={fieldError("address")}
      >
        {(props) => (
          <Textarea
            {...props}
            {...register("address")}
            placeholder={t("organization.branches.form.addressPlaceholder")}
            readOnly={isSubmitting}
            className="min-h-24"
          />
        )}
      </FormField>

      {unconfirmed ? <FieldError message={t("organization.mutationUnconfirmed")} /> : errors.root?.server && (
        <FieldError message={t(errors.root.server.message)} />
      )}

      <div className="flex flex-col gap-2 sm:flex-row sm:justify-end">
        <Button
          type="button"
          variant="outline"
          onClick={onCancel}
          disabled={isSubmitting}
          className="h-11"
        >
          {t("organization.branches.form.cancel")}
        </Button>

        <Button type="submit" disabled={isSubmitting || unconfirmed} className="h-11">
          <span role="status">
            {isSubmitting
              ? t("organization.branches.form.submitting")
              : submitLabel}
          </span>
        </Button>
      </div>
    </form>
  );
}
