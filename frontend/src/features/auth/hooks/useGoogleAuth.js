import { useLayoutEffect, useMemo, useRef, useState, useSyncExternalStore } from "react"
import { useLocation } from "react-router"
import { googleControls, googleView } from "../lib/googleAuthUi"
import { useAuth } from "./useAuth"

const empty = () => null
const subscribe = () => () => {}

export function useGoogleAuth(entry = true) {
  const { google, status, canStartGuestAction } = useAuth()
  const location = useLocation()
  const lifecycle = entry ? google : null
  const read = lifecycle?.getSnapshot ?? empty
  const snapshot = useSyncExternalStore(lifecycle?.subscribe ?? subscribe, read, read)
  const [rejection, report] = useState(null)
  const [localBusy, setBusy] = useState(false)
  const validating = useRef(false)
  const active = useRef(null)
  const controls = useMemo(() => googleControls(lifecycle, report), [lifecycle])

  useLayoutEffect(() => {
    active.current = { controls, location }
    return () => {
      active.current = null
      controls.cancel()
    }
  }, [controls, location])

  // Form validation starts before React commits the disabled buttons.
  function setLocalBusy(value) {
    validating.current = value
    setBusy(value)
  }

  function onNavigate() {
    if (active.current?.controls !== controls || active.current.location !== location) return
    active.current = null
    controls.cancel()
  }

  function canAct() {
    return active.current?.controls === controls && active.current.location === location &&
      !validating.current && canStartGuestAction() && read() === snapshot
  }

  const view = googleView(snapshot, status, localBusy,
    rejection?.snapshot === snapshot ? rejection.message : null)
  return {
    setLocalBusy, onNavigate,
    blocked: status === "authenticating" || ["submitting", "settling"].includes(snapshot?.status),
    section: { view, controls, snapshot, canAct },
  }
}
