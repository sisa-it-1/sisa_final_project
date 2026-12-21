// 業務・割当・報告・招待のステータス表示を決める純粋関数。
// API の enum や状態遷移は変えず、表示上の色・文言キー・並び順だけを扱う。

const STATUS_MODELS = Object.freeze({
  // 業務（tasks）
  task: {
    DRAFT: "gray",
    PUBLISHED: "blue",
    CANCELLED: "gray",
  },
  // 割当（task_assignments）
  assignment: {
    ASSIGNED: "blue",
    IN_REVIEW: "amber",
    APPROVED: "green",
    REJECTED: "red",
    CANCELLED: "gray",
  },
  // 報告（reports）
  report: {
    SUBMITTED: "amber",
    APPROVED: "green",
    REJECTED: "red",
  },
  // スタッフ招待（invitations）。EXPIRED は API の status ではなく、PENDING かつ expired の表示用
  invitation: {
    PENDING: "blue",
    ACCEPTED: "green",
    REVOKED: "gray",
    EXPIRED: "red",
  },
})

const LABEL_PREFIX = Object.freeze({
  task: "task.status.",
  assignment: "reportFlow.assignmentStatus.",
  report: "reports.",
  invitation: "organization.invitations.status.",
})

export const UNKNOWN_STATUS_KEY = "common.unknownStatus"

// 対象ドメインに存在しない状態は「不明なステータス」として中立色で表示する
export function statusBadgeModel(domain, status) {
  const tones = STATUS_MODELS[domain]
  if (!tones || typeof status !== "string" || !Object.hasOwn(tones, status)) {
    return { known: false, tone: "neutral", labelKey: UNKNOWN_STATUS_KEY }
  }
  return { known: true, tone: tones[status], labelKey: LABEL_PREFIX[domain] + status }
}

// 期限間近の基準（時間）。プロジェクトに既存の基準がないため 24 時間とする
export const DUE_SOON_HOURS = 24
const DUE_SOON_MS = DUE_SOON_HOURS * 60 * 60 * 1000

const OPEN_ASSIGNMENT_STATUSES = new Set(["ASSIGNED", "IN_REVIEW", "REJECTED"])

// 期限表示。期限超過はサーバーの overdue フラグだけを使い、
// 承認済み・取消済み・不明な状態には期限の補助表示を出さない
export function assignmentDeadline(assignment, now = Date.now()) {
  if (!OPEN_ASSIGNMENT_STATUSES.has(assignment?.status)) return null
  if (assignment.overdue === true) return "overdue"
  if (typeof assignment.dueAt !== "string") return null
  // API の LocalDateTime はブラウザのローカル時刻として解釈する（formatDateTime と同じ）
  const due = Date.parse(assignment.dueAt)
  if (!Number.isFinite(due)) return null
  return due > now && due - now <= DUE_SOON_MS ? "dueSoon" : null
}

const PAGE_PRIORITY = Object.freeze({ REJECTED: 1, ASSIGNED: 2, IN_REVIEW: 3, APPROVED: 4, CANCELLED: 5 })

function pagePriority(assignment) {
  if (assignment?.overdue === true && OPEN_ASSIGNMENT_STATUSES.has(assignment.status)) return 0
  return PAGE_PRIORITY[assignment?.status] ?? 6
}

// 表示中のページ内だけで未完了の割当を先に並べる。同じグループ内はサーバーの順序（期限順）を保つ。
// サーバーのページングを越えた全体の並び替えではない
export function sortAssignmentsForPage(items) {
  if (!Array.isArray(items)) return []
  return items
    .map((item, index) => ({ item, index, priority: pagePriority(item) }))
    .sort((a, b) => a.priority - b.priority || a.index - b.index)
    .map(({ item }) => item)
}

// 報告履歴は revisionNo の降順（RPT-API-05）。最新は 1 ページ目の最大 revision のみ。
// 2 ページ目以降には最新の報告は含まれない。
// 履歴は閲覧範囲（ALL / OWN_ONLY）で絞られるため、これは「閲覧可能な最新」であり割当全体の最新とは限らない
export function latestReportId(page, items) {
  if (page !== 0 || !Array.isArray(items) || items.length === 0) return null
  let latest = null
  for (const item of items) {
    if (!Number.isSafeInteger(item?.revisionNo)) continue
    if (latest === null || item.revisionNo > latest.revisionNo) latest = item
  }
  return latest?.id ?? null
}

// 承認待ち一覧で店舗を個別に選べるかを、GET /tenants/me の現在の会社の役割だけで決める。
// HQ_ADMIN はサーバー上すべての有効店舗を検討できる（"all"）。
// それ以外・不明・取得前は店舗ごとの検討権限を確認できないため個別選択を出さない（"unscoped"）
export function reviewableBranchMode(myTenants, tenantId) {
  if (!Array.isArray(myTenants) || tenantId == null) return "unscoped"
  const current = myTenants.find(tenant => tenant?.tenantId === String(tenantId))
  return current?.role === "HQ_ADMIN" ? "all" : "unscoped"
}
