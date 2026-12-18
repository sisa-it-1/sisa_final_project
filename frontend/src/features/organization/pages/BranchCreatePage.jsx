import { useNavigate } from "react-router";
import { useTranslation } from "react-i18next";
import { PageHeader } from "@/components/layout/PageHeader";
import { BranchForm } from "../components/BranchForm";
import { createMockBranch } from "../mocks/organization";

export default function BranchCreatePage() {
  const { t } = useTranslation();
  const navigate = useNavigate();

  function handleCreate(values) {
    createMockBranch(values);
    navigate("/organization/branches", { replace: true });
  }

  function handleCancel() {
    navigate("/organization/branches");
  }

  return (
    <div className="space-y-6">
      <PageHeader title={t("organization.branches.create.title")} />

      <p className="text-sm text-muted-foreground">
        {t("organization.branches.mockNotice")}
      </p>

      <div className="max-w-xl rounded-xl border bg-card p-4 sm:p-6">
        <BranchForm
          submitLabel={t("organization.branches.form.create")}
          onSubmit={handleCreate}
          onCancel={handleCancel}
        />
      </div>
    </div>
  );
}
