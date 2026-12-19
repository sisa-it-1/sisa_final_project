import { useState } from "react"
import { Link, useParams, useSearchParams } from "react-router"
import { useAssignment, useUpdateAssignee } from "../hooks/useAssignmentQueries"

export default function AssignmentDetailPage() {
  const { assignmentId } = useParams()
  const [searchParams] = useSearchParams()
  const tenantId = searchParams.get("tenantId") ?? ""
  const assignmentQuery = useAssignment(tenantId, assignmentId)

  if (!tenantId) return <p>테넌트 정보가 없습니다.</p>
  if (assignmentQuery.isPending) return <p>할당 업무를 불러오는 중입니다...</p>
  if (assignmentQuery.error) {
    return <p role="alert">할당 업무 조회에 실패했습니다.</p>
  }
  if (!assignmentQuery.data) return <p>할당 업무를 찾을 수 없습니다.</p>

  return (
    <AssignmentEditor
      key={`${assignmentQuery.data.id}-${assignmentQuery.data.version}`}
      assignment={assignmentQuery.data}
      tenantId={tenantId}
      assignmentId={assignmentId}
    />
  )
}

function AssignmentEditor({ assignment, tenantId, assignmentId }) {
  const [membershipId, setMembershipId] = useState(
    assignment.assigneeMembershipId == null
      ? ""
      : String(assignment.assigneeMembershipId),
  )
  const updateAssignee = useUpdateAssignee(tenantId, assignmentId)

  async function handleSubmit(event) {
    event.preventDefault()

    if (membershipId && !/^[1-9]\d*$/.test(membershipId)) {
      window.alert("올바른 멤버십 ID를 입력해 주세요.")
      return
    }

    await updateAssignee.mutateAsync({
      version: assignment.version,
      assigneeMembershipId: membershipId ? membershipId : null,
    })
  }

  return (
    <main className="mx-auto w-full max-w-3xl space-y-6 p-6">
      <header>
        <h1 className="text-2xl font-bold">할당 업무 상세</h1>
        <p className="text-sm text-muted-foreground">할당 ID: {assignment.id}</p>
      </header>

      <section className="space-y-2 rounded-lg border p-4">
        <h2 className="text-lg font-semibold">{assignment.title}</h2>
        <p>상태: {assignment.status}</p>
        <p>지점 ID: {assignment.branchId}</p>
        <p>마감: {assignment.dueAt ?? "미정"}</p>
        <p>기한 초과: {assignment.overdue ? "예" : "아니요"}</p>
        <p>제출 가능: {assignment.canSubmit ? "예" : "아니요"}</p>
        <p className="whitespace-pre-wrap">{assignment.content}</p>
      </section>

      <form onSubmit={handleSubmit} className="space-y-4 rounded-lg border p-4">
        <h2 className="font-semibold">담당자 변경</h2>
        <label className="block space-y-1">
          <span>담당자 멤버십 ID</span>
          <input
            className="w-full rounded-md border p-2"
            value={membershipId}
            onChange={(event) => setMembershipId(event.target.value)}
            placeholder="멤버십 ID 입력 (빈 값은 담당자 해제)"
          />
        </label>
        <button type="submit" disabled={updateAssignee.isPending}
          className="rounded-md bg-primary px-4 py-2 text-primary-foreground disabled:opacity-50">
          {updateAssignee.isPending ? "변경 중..." : "담당자 변경"}
        </button>
        {updateAssignee.error && (
          <p role="alert">담당자 변경에 실패했습니다. 권한과 멤버십 ID를 확인해 주세요.</p>
        )}
      </form>

      <Link className="underline" to={`/assignments?tenantId=${tenantId}`}>
        할당 업무 목록으로
      </Link>
    </main>
  )
}
