export function extractInvitationToken(hash) {
  if (typeof hash !== "string" || !hash.startsWith("#")) {
    return null
  }

  const params = new URLSearchParams(hash.slice(1))
  const tokens = params.getAll("token")

  if (tokens.length !== 1 || !tokens[0]) {
    return null
  }

  return tokens[0]
}
