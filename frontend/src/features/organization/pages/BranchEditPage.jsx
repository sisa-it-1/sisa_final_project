import { Link, useNavigate, useParams } from "react-router";
import { useTranslation } from "react-i18next";
import { EmptyState } from "@/components/common/EmptyState";
import { PageHeader } from "@/components/layout/PageHeader";
import { BranchForm } from "../components/BranchForm";
import { mockBranches, updateMockBranch } from "../mocks/organization";

export default function BranchEditPage() {
  const { t } = useTranslation();
  const { branchId } = useParams();
  const navigate = useNavigate();

  const branch = mockBranches.find((branch) => branch.id === branchId);

  function handleUpdate(values) {
    const updatedBranch = updateMockBranch(branchId, values);

    if (!updatedBranch) {
      throw new Error("Branch not found");
    }

    navigate(`/organization/branches/${branchId}`, { replace: true });
  }

  function handleCancel() {
    navigate(`/organization/branches/${branchId}`);
  }

  if (!branch) {
    return (
      <div className="space-y-6">
        <PageHeader title={t("organization.branches.edit.title")} />

        <EmptyState
          title={t("notFound.title")}
          description={t("notFound.description")}
          action={
            <Link
              to="/organization/branches"
              className="text-sm font-medium text-primary underline"
            >
              {t("organization.branches.title")}
            </Link>
          }
        />
      </div>
    );
  }

  return (
    <div className="space-y-6">
      <PageHeader title={t("organization.branches.edit.title")} />

      <p className="text-sm text-muted-foreground">
        {t("organization.branches.mockNotice")}
      </p>

      <div className="max-w-xl rounded-xl border bg-card p-4 sm:p-6">
        <BranchForm
          key={branch.id}
          initialValues={branch}
          submitLabel={t("organization.branches.form.update")}
          onSubmit={handleUpdate}
          onCancel={handleCancel}
        />
      </div>
    </div>
  );
}
