// コミュニティの API を呼べる状態かどうかと、Query のキーの先頭を決める
// キーには利用者 ID と会社 ID を入れ、会社を切り替えたら別のキャッシュになるようにする
export function communityContext({ user, scope, tenantId } = {}, mode = null) {
  const userId = user?.userId ?? null
  const tenant = tenantId === null || tenantId === undefined ? "" : String(tenantId)
  const ready = userId !== null && scope === "TENANT" && tenant !== ""
  return {
    ready,
    base: ["community", userId, ready ? tenant : null, mode],
  }
}

// 2つのキーの先頭が同じ利用者・同じ会社・同じモードかどうか
export function isSameContext(a, b) {
  if (!Array.isArray(a) || !Array.isArray(b) || a.length !== b.length) return false
  return a.every((value, index) => value === b[index])
}

// 翻訳の状態のうち、今の会社で最後に呼んだ翻訳の分だけを返す
// latest は最後に送った翻訳（会社と要求 ID）。会社を切り替えると null に戻す
// 前の会社の翻訳や、同じ会社でも古い要求の結果・エラーは、後から届いても表示しない
export function resultInContext({ variables, data, error, isError, isPending }, latest, base) {
  const current =
    latest !== null &&
    latest !== undefined &&
    isSameContext(latest.context, base) &&
    isSameContext(variables?.context, base) &&
    variables?.requestId === latest.requestId
  return {
    data: current ? data : undefined,
    error: current ? error : null,
    isError: current && isError,
    isPending: current && isPending,
  }
}