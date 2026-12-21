// スタッフ招待画面の表示を決める純粋関数。API の契約・招待の権限・有効期限の判定は変えない

// 一覧に表示する状態。期限切れの判定はサーバーの expired フラグだけを使い、ブラウザの時計では判定しない
export function invitationDisplayStatus(invitation) {
  if (invitation?.status === "PENDING" && invitation.expired === true) return "EXPIRED"
  return invitation?.status
}

// 招待先の店舗の初期値と案内
// - 本部管理者（HQ_ADMIN）は会社のすべての有効な店舗に招待できる（GET /branches は有効な店舗をすべて返す）
//   → 有効な店舗が1件だけなら、その店舗を最初から選ぶ
// - 一般社員（MEMBER）は、店長（MANAGER）として所属している店舗にだけスタッフを招待できる。
//   GET /branches は所属店舗を返すが店舗ごとの権限は含まないため、招待できる店舗を画面では確定できない
//   → 所属店舗が1件でも自動では選ばず、利用者に選んでもらう（最終的な判定はサーバー）
export function invitationBranchChoice({ inviterRole, branches }) {
  const active = (Array.isArray(branches) ? branches : []).filter(branch => branch?.status === "ACTIVE")
  if (active.length === 0) return { branches: active, defaultBranchId: "", notice: "none" }
  if (inviterRole === "HQ_ADMIN") {
    return active.length === 1
      ? { branches: active, defaultBranchId: String(active[0].id), notice: "single" }
      : { branches: active, defaultBranchId: "", notice: null }
  }
  return { branches: active, defaultBranchId: "", notice: "managerOnly" }
}

// 発行した招待リンクは、発行した利用者・会社の画面でだけ表示する。会社や利用者が変わったら表示しない
// （一覧 API は招待リンクを返さないため、リンクは発行直後のこの画面の中だけに持つ。保存はしない）
export function issuedInvitationFor(issued, { userId, tenantId } = {}) {
  if (!issued || userId == null || tenantId == null) return null
  if (String(issued.userId) !== String(userId) || String(issued.tenantId) !== String(tenantId)) return null
  return issued
}

// クリップボードへのコピー。書き込みが成功したときだけ "copied" を返す
// - "unsupported": Clipboard API を使えない（http の画面、古いブラウザなど）
// - "failed": 権限がない、または書き込みに失敗した
export async function copyToClipboard(text, clipboard = globalThis.navigator?.clipboard) {
  if (typeof text !== "string" || text === "") return "failed"
  if (!clipboard || typeof clipboard.writeText !== "function") return "unsupported"
  try {
    await clipboard.writeText(text)
    return "copied"
  } catch {
    return "failed"
  }
}
