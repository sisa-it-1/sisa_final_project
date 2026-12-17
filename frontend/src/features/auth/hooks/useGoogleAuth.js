import { useLayoutEffect, useMemo, useState, useSyncExternalStore } from "react"
import { googleControls, googleView } from "../lib/googleAuthUi"
import { useAuth } from "./useAuth"

const empty = () => null
const subscribe = () => () => {}

export function useGoogleAuth(entry = true) {
  const { google, status } = useAuth()
  const lifecycle = entry ? google : null
  const read = lifecycle?.getSnapshot ?? empty
  const snapshot = useSyncExternalStore(lifecycle?.subscribe ?? subscribe, read, read)
  const [rejection, report] = useState(null)
  const [localBusy, setLocalBusy] = useState(false)
  const controls = useMemo(() => googleControls(lifecycle, report), [lifecycle])
  useLayoutEffect(() => controls.cancel, [controls])

  const view = googleView(snapshot, status, localBusy,
    rejection?.snapshot === snapshot ? rejection.message : null)
  return {
    setLocalBusy,
    cancel: controls.cancel,
    blocked: status === "authenticating" || ["submitting", "settling"].includes(snapshot?.status),
    section: { view, controls, snapshot, read },
  }
}
