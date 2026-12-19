import { useLayoutEffect, useState, useSyncExternalStore } from "react"
import { createTaskWriteFlow } from "../lib/taskWriteFlow.js"

export function useTaskWriteFlow(detail) {
  const [flow] = useState(() => createTaskWriteFlow(detail))
  const state = useSyncExternalStore(flow.subscribe, flow.getSnapshot, flow.getSnapshot)
  useLayoutEffect(() => {
    flow.activate()
    return () => flow.deactivate()
  }, [flow])
  return { flow, state }
}
