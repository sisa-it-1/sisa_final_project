import { Clock, Mail, Store } from "lucide-react"
import { useEffect, useState } from "react"
import { useTranslation } from "react-i18next"
import { PageHeader } from "@/components/layout/PageHeader"
import { EmptyState } from "@/components/common/EmptyState"
import { Button } from "@/components/ui/button"
import InvitationForm from "../components/InvitationForm"
import {
  mockBranches,
  mockInvitations,
  getMockInvitationDisplayStatus,
  createMockInvitation,
  revokeMockInvitation,
} from "../mocks/organization"

const statuses = ["PENDING", "ACCEPTED", "REVOKED", "EXPIRED"]

const statusClassNames = {
  PENDING: "bg-primary/10 text-primary",
  ACCEPTED: "bg-green-100 text-green-700",
  REVOKED: "bg-muted text-muted-foreground",
  EXPIRED: "bg-destructive/10 text-destructive",
}

export default function InvitationManagePage() {
  const { t, i18n } = useTranslation()

  const [selectedStatus, setSelectedStatus] = useState("")
  const [selectedBranchId, setSelectedBranchId] = useState("")
  const [now, setNow] = useState(() => Date.now())
  const [showForm, setShowForm] = useState(false)
  const [invitations, setInvitations] = useState(() => [...mockInvitations])

  const [revokeTargetId, setRevokeTargetId] = useState(null)
  const [revokeFeedback, setRevokeFeedback] = useState(null)

  useEffect(() => {
    const intervalId = setInterval(() => {
      setNow(Date.now())
    }, 60 * 1000)

    return () => clearInterval(intervalId)
  }, [])

  const filteredInvitations = invitations.filter(
    invitation =>
      (selectedStatus === "" ||
        getMockInvitationDisplayStatus(invitation, now) === selectedStatus) &&
      (selectedBranchId === "" || invitation.branchId === selectedBranchId),
  )

  const dateFormatter = new Intl.DateTimeFormat(i18n.language, {
    dateStyle: "medium",
    timeStyle: "short",
    timeZone: "UTC",
  })

  function handleCreateInvitation(values) {
    const result = createMockInvitation(values)

    if (result.ok) {
      setInvitations([...mockInvitations])
      setShowForm(false)
      setNow(Date.now())
      setSelectedStatus("")
      setSelectedBranchId("")
      setRevokeTargetId(null)
      setRevokeFeedback(null)
    }

    return result
  }

  function handleRequestRevoke(invitationId) {
    setRevokeFeedback(null)
    setRevokeTargetId(invitationId)
  }

  function handleCancelRevoke() {
    setRevokeTargetId(null)
  }

  function handleConfirmRevoke(invitationId) {
    if (revokeTargetId !== invitationId) return

    const result = revokeMockInvitation(invitationId)

    setRevokeTargetId(null)

    if (result.ok) {
      setInvitations([...mockInvitations])
      setNow(Date.now())

      setRevokeFeedback({
        type: "success",
        message: "organization.invitations.revoke.success",
      })
    } else {
      setRevokeFeedback({
        type: "error",
        message: "organization.invitations.revoke.failed",
      })
    }
  }

  return (
    <div className="space-y-6">
      <PageHeader
        title={t("organization.invitations.title")}
        description={t("organization.invitations.description")}
      />

      <p className="text-sm text-muted-foreground">
        {t("organization.invitations.mockNotice")}
      </p>

      {showForm ? (
        <section className="space-y-5 rounded-xl border bg-card p-4 sm:p-6">
          <h2 className="text-lg font-semibold">
            {t("organization.invitations.form.title")}
          </h2>

          <InvitationForm
            branches={mockBranches}
            onSubmit={handleCreateInvitation}
            onCancel={() => setShowForm(false)}
          />
        </section>
      ) : (
        <Button onClick={() => setShowForm(true)}>
          {t("organization.invitations.form.title")}
        </Button>
      )}

      {revokeFeedback && (
        <p
          role={revokeFeedback.type === "error" ? "alert" : "status"}
          className={`rounded-md border p-3 text-sm ${
            revokeFeedback.type === "error"
              ? "bg-destructive/10 text-destructive"
              : "bg-primary/10 text-primary"
          }`}
        >
          {t(revokeFeedback.message)}
        </p>
      )}

      <div className="grid gap-4 sm:grid-cols-2">
        <div className="grid gap-2">
          <label
            htmlFor="invitation-status-filter"
            className="text-sm font-medium"
          >
            {t("organization.invitations.filter.status")}
          </label>

          <select
            id="invitation-status-filter"
            value={selectedStatus}
            onChange={event => {
              setSelectedStatus(event.target.value)
              setRevokeTargetId(null)
            }}
            className="h-11 rounded-md border bg-background px-3 text-sm"
          >
            <option value="">
              {t("organization.invitations.filter.allStatuses")}
            </option>

            {statuses.map(status => (
              <option key={status} value={status}>
                {t(`organization.invitations.status.${status}`)}
              </option>
            ))}
          </select>
        </div>

        <div className="grid gap-2">
          <label
            htmlFor="invitation-branch-filter"
            className="text-sm font-medium"
          >
            {t("organization.invitations.filter.branch")}
          </label>

          <select
            id="invitation-branch-filter"
            value={selectedBranchId}
            onChange={event => {
              setSelectedBranchId(event.target.value)
              setRevokeTargetId(null)
            }}
            className="h-11 rounded-md border bg-background px-3 text-sm"
          >
            <option value="">
              {t("organization.invitations.filter.allBranches")}
            </option>

            {mockBranches.map(branch => (
              <option key={branch.id} value={branch.id}>
                {branch.name}
              </option>
            ))}
          </select>
        </div>
      </div>

      {filteredInvitations.length === 0 ? (
        <EmptyState />
      ) : (
        <ul className="grid gap-4 sm:grid-cols-2 xl:grid-cols-3">
          {filteredInvitations.map(invitation => {
            const displayStatus = getMockInvitationDisplayStatus(
              invitation,
              now,
            )

            const branch = mockBranches.find(
              branch => branch.id === invitation.branchId,
            )

            const canRevoke = invitation.status === "PENDING"
            const isConfirming = revokeTargetId === invitation.id

            return (
              <li
                key={invitation.id}
                className="space-y-4 rounded-xl border bg-card p-4 text-card-foreground"
              >
                <div className="flex items-start gap-3">
                  <div className="flex size-10 shrink-0 items-center justify-center rounded-lg bg-primary/10 text-primary">
                    <Mail aria-hidden="true" className="size-5" />
                  </div>

                  <div className="min-w-0 flex-1 space-y-1">
                    <h2 className="font-semibold wrap-anywhere">
                      {invitation.email}
                    </h2>

                    <p className="text-sm text-muted-foreground">
                      {t(
                        `organization.members.tenantRole.${invitation.tenantRole}`,
                      )}
                    </p>
                  </div>

                  <span
                    className={`shrink-0 rounded-full px-2.5 py-1 text-xs font-medium ${
                      statusClassNames[displayStatus]
                    }`}
                  >
                    {t(`organization.invitations.status.${displayStatus}`)}
                  </span>
                </div>

                <div className="space-y-3 border-t pt-4">
                  <div className="flex items-start gap-2">
                    <Store
                      aria-hidden="true"
                      className="mt-0.5 size-4 shrink-0 text-muted-foreground"
                    />

                    <div className="min-w-0 flex-1">
                      <p className="text-sm font-medium wrap-anywhere">
                        {invitation.branchId === null
                          ? t("organization.invitations.noBranch")
                          : branch?.name ||
                            t("organization.members.unknownBranch")}
                      </p>

                      {invitation.branchRole && (
                        <p className="text-xs text-muted-foreground">
                          {t(
                            `organization.members.branchRole.${invitation.branchRole}`,
                          )}
                        </p>
                      )}
                    </div>
                  </div>

                  <div className="flex items-start gap-2">
                    <Clock
                      aria-hidden="true"
                      className="mt-0.5 size-4 shrink-0 text-muted-foreground"
                    />

                    <div className="min-w-0 flex-1">
                      <p className="text-xs text-muted-foreground">
                        {t("organization.invitations.expiresAt")}
                      </p>

                      <p className="text-sm wrap-anywhere">
                        {dateFormatter.format(new Date(invitation.expiresAt))}{" "}
                        UTC
                      </p>
                    </div>
                  </div>
                </div>

                {canRevoke && (
                  <div className="space-y-3 border-t pt-4">
                    <Button
                      type="button"
                      variant="outline"
                      className="w-full text-destructive"
                      aria-expanded={isConfirming}
                      aria-controls={
                        isConfirming
                          ? `revoke-confirmation-${invitation.id}`
                          : undefined
                      }
                      onClick={() =>
                        isConfirming
                          ? handleCancelRevoke()
                          : handleRequestRevoke(invitation.id)
                      }
                    >
                      {t("organization.invitations.revoke.button")}
                    </Button>

                    {isConfirming && (
                      <section
                        id={`revoke-confirmation-${invitation.id}`}
                        className="space-y-3 rounded-md border border-destructive/30 bg-destructive/5 p-3"
                      >
                        <h3 className="text-sm font-semibold">
                          {t("organization.invitations.revoke.title")}
                        </h3>

                        <p className="text-sm text-muted-foreground">
                          {t("organization.invitations.revoke.description")}
                        </p>

                        <div className="flex flex-wrap gap-2">
                          <Button
                            type="button"
                            variant="outline"
                            onClick={handleCancelRevoke}
                          >
                            {t("organization.invitations.revoke.cancel")}
                          </Button>

                          <Button
                            type="button"
                            variant="destructive"
                            onClick={() => handleConfirmRevoke(invitation.id)}
                          >
                            {t("organization.invitations.revoke.confirm")}
                          </Button>
                        </div>
                      </section>
                    )}
                  </div>
                )}
              </li>
            )
          })}
        </ul>
      )}
    </div>
  )
}
