import { useLayoutEffect, useState, useSyncExternalStore } from "react"
import { createTaskCreationFlow } from "../lib/taskCreationFlow.js"

export function useTaskCreationFlow() {
  const [flow] = useState(createTaskCreationFlow)
  const state = useSyncExternalStore(flow.subscribe, flow.getSnapshot, flow.getSnapshot)
  useLayoutEffect(() => {
    flow.activate()
    return () => flow.deactivate()
  }, [flow])
  return { flow, state }
}
