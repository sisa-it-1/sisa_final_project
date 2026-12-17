import { useSyncExternalStore } from "react"
import { AuthContext } from "./AuthContext"

export function AuthProvider({ owner, children }) {
  const snapshot = useSyncExternalStore(owner.subscribe, owner.getSnapshot, owner.getSnapshot)
  return (
    <AuthContext.Provider value={{ ...snapshot, ...owner.actions, checkSession: owner.checkSession }}>
      {children}
    </AuthContext.Provider>
  )
}
