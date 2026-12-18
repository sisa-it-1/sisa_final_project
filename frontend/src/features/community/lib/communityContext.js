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

// 翻訳の状態のうち、今の会社で呼んだものだけを返す
// 会社を切り替える前に呼んだ翻訳は、後から結果やエラーが届いても表示しない
export function resultInContext({ variables, data, error, isError, isPending }, base) {
  const current = isSameContext(variables?.context, base)
  return {
    data: current ? data : undefined,
    error: current ? error : null,
    isError: current && isError,
    isPending: current && isPending,
  }
}