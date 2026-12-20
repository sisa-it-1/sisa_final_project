import { useState } from "react"
import { Link, useParams, useOutletContext } from "react-router"
import { useTaskWriteFlow } from "../hooks/useTaskWriteFlow.js"
import { TaskWriteFeedback } from "../components/TaskWriteFeedback"
import { isTaskAccessDenied } from "../lib/taskWriteFlow.js"
import { TaskQueryState } from "../components/TaskQueryState"
import TaskTranslation from "../components/TaskTranslation"
import { taskLongId } from "../lib/taskApiContract.js"
import { canChangeAssignment } from "../lib/taskActionPolicy.js"
import { reportSubmitPath, reportHistoryPath } from "../lib/taskActionPolicy.js"
import { useAssignment, useUpdateAssignee } from "../hooks/useAssignmentQueries"

export default function AssignmentDetailPage() {
  const { assignmentId } = useParams()
  const context = useOutletContext()
  return <AssignmentDetailRoute key={JSON.stringify([context?.userId, context?.tenantId, assignmentId])}
    context={context} assignmentId={assignmentId} />
}

function AssignmentDetailRoute({ context, assignmentId }) {
  const query = useAssignment(context, assignmentId)
  if (!context?.tenantId) return <p>테넌트 정보가 없습니다.</p>
  if (query.isPending || (query.isFetching && !query.isFetchedAfterMount)) return <p>할당 업무를 불러오는 중입니다...</p>
  if (!query.data && query.isError) return <TaskQueryState query={query} />
  if (!query.data) return <p>할당 업무를 찾을 수 없습니다.</p>
  return <AssignmentDetailSession query={query} context={context} assignmentId={assignmentId} />
}

function AssignmentDetailSession({ query, context, assignmentId }) {
  const { flow, state } = useTaskWriteFlow(query.data)
  const blocked = state.phase !== "ready" || query.isError || query.isFetching || state.hidden
  const hidden = state.hidden || isTaskAccessDenied(query.error)
  return (
    <div className="mx-auto max-w-3xl space-y-4">
      <TaskWriteFeedback state={state} query={query} onReload={() => flow.reload(query.refetch)} />
      {!hidden && <AssignmentEditor key={state.revision} assignment={state.detail} context={context}
        assignmentId={assignmentId} blocked={blocked} submit={write => flow.submit(write, query.refetch)} />}
      {/* 翻訳は保存済みの原文（state.detail）が対象。再読み込みで version が一致すれば結果を引き継ぐ */}
      {!hidden && <TaskTranslation kind="assignment" context={context} detail={state.detail}
        onReload={() => flow.reload(query.refetch)} reloading={state.phase === "reloading" || query.isFetching} />}
      {hidden && <Link className="underline" to="/assignments">할당 업무 목록으로</Link>}
    </div>
  )
}

function AssignmentEditor({ assignment, context, assignmentId, blocked, submit }) {
  const [membershipId, setMembershipId] = useState(
    assignment.assigneeMembershipId == null
      ? ""
      : String(assignment.assigneeMembershipId),
  )
  const updateAssignee = useUpdateAssignee(context, assignmentId)
  const canChange = canChangeAssignment(assignment.status)
  const submitPath = reportSubmitPath(assignment)
  const historyPath = submitPath ? null : reportHistoryPath(assignment)

  async function handleSubmit(event) {
    event.preventDefault()
    if (blocked || !canChange) return

    try {
      if (membershipId) taskLongId(membershipId, "assigneeMembershipId")
    } catch {
      window.alert("올바른 멤버십 ID를 입력해 주세요.")
      return
    }

    await submit(() => updateAssignee.mutateAsync({
      version: assignment.version,
      assigneeMembershipId: membershipId ? membershipId : null,
    }))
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

      {canChange && (
        <form onSubmit={handleSubmit} className="space-y-4 rounded-lg border p-4">
          <h2 className="font-semibold">담당자 변경</h2>
          <label className="block space-y-1">
            <span>담당자 멤버십 ID</span>
            <input
              className="w-full rounded-md border p-2"
              value={membershipId}
              disabled={blocked}
              onChange={(event) => setMembershipId(event.target.value)}
              placeholder="멤버십 ID 입력 (빈 값은 담당자 해제)"
            />
          </label>
          <button type="submit" disabled={blocked || updateAssignee.isPending}
            className="rounded-md bg-primary px-4 py-2 text-primary-foreground disabled:opacity-50">
            {updateAssignee.isPending ? "변경 중..." : "담당자 변경"}
          </button>
        </form>
      )}

      {submitPath && (
        <Link to={submitPath}
          className="inline-block rounded-md bg-primary px-4 py-2 text-primary-foreground">
          {assignment.status === "REJECTED" ? "보고 재제출" : "보고 작성"}
        </Link>
      )}
      {historyPath && (
        <Link className="block underline" to={historyPath}>
          보고 이력 보기
        </Link>
      )}

      <Link className="underline" to="/assignments">
        할당 업무 목록으로
      </Link>
    </main>
  )
}
