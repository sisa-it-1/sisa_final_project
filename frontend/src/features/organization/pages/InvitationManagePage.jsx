import { Clock, Mail } from "lucide-react"
import { useEffect, useRef, useState } from "react"
import { useQuery, useQueryClient } from "@tanstack/react-query"
import { useOutletContext } from "react-router"
import { getApiErrorKey } from "@/api/errorMessages"
import { protectedApi } from "@/api/protectedApi"
import { useTranslation } from "react-i18next"
import { toast } from "sonner"
import { formatDateTime } from "@/lib/formatDateTime.js"
import { PageHeader } from "@/components/layout/PageHeader"
import { EmptyState } from "@/components/common/EmptyState"
import { StatusBadge } from "@/components/common/StatusBadge"
import { Button } from "@/components/ui/button"
import InvitationForm from "../components/InvitationForm"
import IssuedInvitationLink from "../components/IssuedInvitationLink"
import { invitationListOptions, issueInvitation, revokeInvitation } from "../api/organizationQueries"
import { OrganizationPagination, OrganizationQueryState } from "../components/OrganizationPageControls"
import { useActiveBranches } from "../hooks/useActiveBranches"
import { useOrganizationRole } from "../hooks/useOrganizationRole"
import { isTenantCreationUnconfirmed as isUnconfirmed } from "../api/createTenantMutation"
import { nativeSelectClassName } from "@/components/ui/nativeSelect"
import {
  copyToClipboard,
  invitationBranchChoice,
  invitationDisplayStatus,
  issuedInvitationFor,
} from "../lib/invitationView"

const statuses = ["PENDING", "ACCEPTED", "REVOKED"]

export default function InvitationManagePage() {
  const { t, i18n } = useTranslation()

  const context = useOutletContext()
  const client = useQueryClient()
  const role = useOrganizationRole()
  const branches = useActiveBranches()
  const [selectedStatus, setSelectedStatus] = useState("")
  const [selectedBranchId, setSelectedBranchId] = useState("")
  const [page, setPage] = useState(0)
  const [showForm, setShowForm] = useState(false)
  // 発行直後の招待リンク。発行した利用者・会社と一緒に持ち、別の会社では表示しない。保存はしない
  const [issued, setIssued] = useState(null)
  const [revokeTargetId, setRevokeTargetId] = useState(null)
  const [revokeFeedback, setRevokeFeedback] = useState(null)
  const [working, setWorking] = useState(false)
  const [uncertain, setUncertain] = useState(false)
  const inFlight = useRef(false)
  const linkInput = useRef(null)
  const contextKey = `${context.userId}:${context.tenantId}`
  const [shownContextKey, setShownContextKey] = useState(contextKey)

  // 会社・利用者が変わったら、前の会社の招待リンク・入力・絞り込みを残さない（前回の描画の値と比べる React の書き方）
  if (shownContextKey !== contextKey) {
    setShownContextKey(contextKey)
    setIssued(null)
    setShowForm(false)
    setSelectedStatus("")
    setSelectedBranchId("")
    setPage(0)
    setRevokeTargetId(null)
    setRevokeFeedback(null)
    setUncertain(false)
  }

  const visibleIssued = issuedInvitationFor(issued, context)
  // コピーが終わった時点で同じ招待リンクを表示しているかを確かめるため、最新の表示を覚えておく
  const latestIssued = useRef(visibleIssued)
  useEffect(() => {
    latestIssued.current = visibleIssued
  }, [visibleIssued])
  const list = useQuery(invitationListOptions(protectedApi, context, {
    branchId: selectedBranchId, status: selectedStatus, page,
  }))
  const visibleInvitations = list.data?.items ?? []
  const inviteAllowed = list.isSuccess && role.isSuccess && branches.isSuccess
  const branchChoice = invitationBranchChoice({ inviterRole: role.role, branches: branches.data })

  async function change(operation) {
    if (inFlight.current || uncertain) return { ok: false }
    inFlight.current = true
    setWorking(true)
    try {
      const result = await operation()
      await client.invalidateQueries({ queryKey: ["organization", "invitations", context.userId, context.tenantId] })
      return { ok: true, result }
    } catch (error) {
      if (isUnconfirmed(error)) setUncertain(true)
      return { ok: false, errorKey: error.code === "ORG_INVITATION_CONFLICT"
        ? "organization.invitations.form.errors.duplicate" : getApiErrorKey(error) }
    } finally {
      inFlight.current = false
      setWorking(false)
    }
  }

  async function handleCreateInvitation(values) {
    // 発行を始めた利用者・会社。応答が届く前に会社を切り替えた場合、そのリンクは表示しない
    const origin = { userId: context.userId, tenantId: context.tenantId }
    const result = await change(() => issueInvitation(protectedApi, values))
    if (result.ok) {
      setIssued({
        ...origin,
        url: new URL(result.result.inviteUrl, window.location.origin).href,
        expiresAt: result.result.expiresAt,
        email: values.email,
      })
      setShowForm(false)
      setPage(0)
      setRevokeFeedback(null)
    }
    return result
  }

  // コピーは招待を発行し直さない。書き込みに成功したときだけ成功と表示し、通知にはリンクを含めない
  async function handleCopy() {
    const target = visibleIssued
    if (!target) return
    const outcome = await copyToClipboard(target.url)
    // コピー中に会社を切り替えた・リンクを閉じた場合は、何も表示しない
    if (latestIssued.current !== target) return
    if (outcome === "copied") {
      toast.success(t("organization.invitations.issued.copied"))
      return
    }
    toast.error(t("organization.invitations.issued.copyFailed"))
    // 手動でコピーできるよう、リンクを選択しておく
    linkInput.current?.focus()
    linkInput.current?.select()
  }

  function handleRequestRevoke(invitationId) {
    setRevokeFeedback(null)
    setRevokeTargetId(invitationId)
  }

  function handleCancelRevoke() {
    setRevokeTargetId(null)
  }

  async function handleConfirmRevoke(invitationId) {
    if (revokeTargetId !== invitationId || working || uncertain) return
    const result = await change(() => revokeInvitation(protectedApi, invitationId))
    setRevokeTargetId(null)
    setRevokeFeedback({ type: result.ok ? "success" : "error", message: result.ok
      ? "organization.invitations.revoke.success" : result.errorKey ?? "organization.invitations.revoke.failed" })
  }

  return (
    <div className="space-y-6">
      <PageHeader
        title={t("organization.invitations.title")}
        description={t("organization.invitations.description")}
      />

      <OrganizationQueryState query={role} />
      <OrganizationQueryState query={branches} />
      <OrganizationQueryState query={list} />
      {uncertain && <p role="alert">{t("organization.mutationUnconfirmed")}</p>}
      {visibleIssued && (
        <IssuedInvitationLink
          issued={visibleIssued}
          linkInputRef={linkInput}
          onCopy={handleCopy}
          onClose={() => setIssued(null)}
        />
      )}

      {inviteAllowed && (showForm ? (
        <section className="space-y-5 rounded-xl border bg-card p-4 sm:p-6">
          <h2 className="text-lg font-semibold">
            {t("organization.invitations.form.title")}
          </h2>

          <InvitationForm
            key={contextKey}
            branches={branchChoice.branches}
            defaultBranchId={branchChoice.defaultBranchId}
            branchNotice={branchChoice.notice}
            staffOnly={role.role !== "HQ_ADMIN"}
            disabled={uncertain || working}
            onSubmit={handleCreateInvitation}
            onCancel={() => setShowForm(false)}
          />
        </section>
      ) : (
        <Button disabled={uncertain} onClick={() => { setIssued(null); setShowForm(true) }}>
          {t("organization.invitations.form.title")}
        </Button>
      ))}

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
        <div className="grid min-w-0 gap-2">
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
              setPage(0)
              setRevokeTargetId(null)
            }}
            className={nativeSelectClassName}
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

        <div className="grid min-w-0 gap-2">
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
              setPage(0)
              setRevokeTargetId(null)
            }}
            className={nativeSelectClassName}
          >
            <option value="">
              {t("organization.invitations.filter.allBranches")}
            </option>

            {(branches.data ?? []).map(branch => (
              <option key={branch.id} value={branch.id}>
                {branch.name}
              </option>
            ))}
          </select>
        </div>
      </div>

      {list.isSuccess && visibleInvitations.length === 0 && <EmptyState />}
      {list.isSuccess && visibleInvitations.length > 0 && (
        <ul className="grid gap-4 sm:grid-cols-2 xl:grid-cols-3">
          {visibleInvitations.map(invitation => {
            const expiry = formatDateTime(invitation.expiresAt, i18n.resolvedLanguage, "UTC")
            const displayStatus = invitationDisplayStatus(invitation)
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

                  {/* 幅が足りないときは状態バッジをメールアドレスの下に回し、アドレスを細かく折り返さない */}
                  <div className="flex min-w-0 flex-1 flex-wrap items-start justify-between gap-x-3 gap-y-2">
                    <h2 className="min-w-0 grow basis-48 font-semibold wrap-anywhere">
                      {invitation.email}
                    </h2>

                    <StatusBadge domain="invitation" status={displayStatus} />
                  </div>
                </div>

                <div className="space-y-3 border-t pt-4">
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
                        {expiry ? `${expiry} UTC` : t("common.dateUnavailable")}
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
                      disabled={uncertain || working}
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
                            disabled={uncertain || working}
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
      {list.isSuccess && <OrganizationPagination data={list.data} onPage={setPage} disabled={working} />}
    </div>
  )
}
