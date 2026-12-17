export async function requestLogout(signOut) {
  try {
    await signOut()
  } catch {
    // The owner publishes the outcome even after the initiating button unmounts.
  }
}

export function loginRedirectState({ logoutNotice, notice }) {
  return logoutNotice || notice ? null : { loginRequired: true }
}
