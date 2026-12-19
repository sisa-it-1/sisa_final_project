import assert from "node:assert/strict"
import { test } from "node:test"
import { classifyTaskWriteError, createTaskWriteFlow } from "../src/features/task/lib/taskWriteFlow.js"

const first = { id: "1", version: 0, title: "Original", content: "Full detail" }
const latest = { id: "1", version: 1, title: "Changed", content: "Fresh full detail" }
const ok = data => ({ isSuccess: true, isError: false, error: null, isFetching: false, data })
function deferred() {
  let resolve
  let reject
  const promise = new Promise((res, rej) => { resolve = res; reject = rej })
  return { promise, resolve, reject }
}
const unexpected = () => assert.fail("Unexpected transport call")

test("both version and invalid-state HTTP 409 require explicit reload", async () => {
  for (const code of ["TASK_VERSION_CONFLICT", "TASK_INVALID_STATUS", "ASSIGNMENT_VERSION_CONFLICT"]) {
    const flow = createTaskWriteFlow(first)
    assert.equal(await flow.submit(async () => { throw { status: 409, code } }, unexpected), false)
    assert.equal(flow.getSnapshot().phase, "reloadRequired")
    assert.equal(flow.getSnapshot().reason, "conflict")
    assert.equal(flow.getSnapshot().detail, first)
    assert.equal(await flow.submit(unexpected, unexpected), false)
  }
})

test("conflict reload never replays the write and resets the editor only on success", async () => {
  const flow = createTaskWriteFlow(first)
  let writes = 0
  await flow.submit(async () => { writes++; throw { status: 409 } }, unexpected)
  await flow.reload(async options => {
    assert.deepEqual(options, { throwOnError: true, cancelRefetch: true })
    return ok(latest)
  })
  assert.equal(writes, 1)
  assert.equal(flow.getSnapshot().phase, "ready")
  assert.equal(flow.getSnapshot().detail, latest)
  assert.equal(flow.getSnapshot().revision, 1)
})

test("resolved error with cached data after conflict keeps the editor locked", async () => {
  const flow = createTaskWriteFlow(first)
  await flow.submit(async () => { throw { status: 409 } }, unexpected)
  assert.equal(await flow.reload(async () => ({ isSuccess: false, isError: true, data: first, error: { status: 503 } })), false)
  assert.equal(flow.getSnapshot().reason, "conflict")
  assert.equal(flow.getSnapshot().reloadFailed, true)
  assert.equal(flow.getSnapshot().revision, 0)
  assert.equal(await flow.submit(unexpected, unexpected), false)
})

test("successful mutation performs exactly one awaited GET and ignores partial response", async () => {
  const flow = createTaskWriteFlow(first)
  const calls = []
  const result = await flow.submit(async () => {
    calls.push("mutation")
    return { id: "1", version: 1 }
  }, async () => { calls.push("GET"); return ok(latest) })
  assert.equal(result, true)
  assert.deepEqual(calls, ["mutation", "GET"])
  assert.equal(flow.getSnapshot().detail, latest)
  assert.equal(flow.getSnapshot().reason, "saved")
})

test("committed mutation with a failed GET must not be reported as failed mutation or replayed", async () => {
  const flow = createTaskWriteFlow(first)
  let writes = 0
  await flow.submit(async () => { writes++ }, async () => { throw { status: 503 } })
  assert.equal(flow.getSnapshot().phase, "reloadRequired")
  assert.equal(flow.getSnapshot().reason, "committed")
  assert.equal(await flow.submit(unexpected, unexpected), false)
  assert.equal(await flow.reload(async () => ok(latest)), true)
  assert.equal(writes, 1)
  assert.equal(flow.getSnapshot().reason, "saved")
})

test("same-tick concurrent update, publish or cancel is blocked throughout write and reload", async () => {
  const flow = createTaskWriteFlow(first)
  const write = deferred()
  const read = deferred()
  const waiting = flow.submit(() => write.promise, () => read.promise)
  assert.equal(flow.getSnapshot().phase, "writing")
  assert.equal(await flow.submit(unexpected, unexpected), false)
  assert.equal(await flow.reload(unexpected), false)
  write.resolve()
  await Promise.resolve()
  assert.equal(flow.getSnapshot().phase, "reloading")
  assert.equal(await flow.submit(unexpected, unexpected), false)
  assert.equal(await flow.reload(unexpected), false)
  read.resolve(ok(latest))
  assert.equal(await waiting, true)
})

test("validation error allows correction without changing the draft or version", async () => {
  const flow = createTaskWriteFlow(first)
  await flow.submit(async () => { throw { status: 400 } }, unexpected)
  assert.equal(flow.getSnapshot().reason, "rejected")
  assert.equal(flow.getSnapshot().phase, "ready")
  assert.equal(flow.getSnapshot().revision, 0)
  assert.equal(flow.getSnapshot().detail, first)
  assert.equal(await flow.submit(async () => {}, async () => ok(latest)), true)
})

test("network or server failures without confirmed rejection require GET before any retry", async () => {
  for (const error of [{ kind: "network" }, { status: 503 }, { kind: "timeout" }, { kind: "cancelled" }]) {
    const flow = createTaskWriteFlow(first)
    await flow.submit(async () => { throw error }, unexpected)
    assert.equal(flow.getSnapshot().reason, "uncertain")
    assert.equal(flow.getSnapshot().phase, "reloadRequired")
    assert.equal(await flow.submit(unexpected, unexpected), false)
  }
})

test("access denied hides old detail and a confirmed new GET can restore it", async () => {
  const flow = createTaskWriteFlow(first)
  await flow.submit(async () => { throw { status: 403 } }, unexpected)
  assert.equal(flow.getSnapshot().hidden, true)
  await flow.reload(async () => { throw { status: 404 } })
  assert.equal(flow.getSnapshot().hidden, true)
  assert.equal(await flow.reload(async () => ok(latest)), true)
  assert.equal(flow.getSnapshot().hidden, false)
})

test("a denied refetch also hides prior detail after otherwise successful mutation", async () => {
  const flow = createTaskWriteFlow(first)
  await flow.submit(async () => {}, async () => { throw { status: 403 } })
  assert.equal(flow.getSnapshot().hidden, true)
  assert.equal(flow.getSnapshot().reason, "committed")
})

test("wrong entity, older version, fetch still active, or unconfirmed GET never unlocks", async () => {
  for (const result of [
    ok({ ...latest, id: "2" }), ok({ ...latest, version: -1 }), { data: latest },
    { ...ok(latest), isFetching: true }, { ...ok(latest), error: new Error("failed") },
  ]) {
    const flow = createTaskWriteFlow(first)
    await flow.submit(async () => {}, async () => result)
    assert.equal(flow.getSnapshot().phase, "reloadRequired")
    assert.equal(flow.getSnapshot().revision, 0)
  }
})

test("unmount before mutation completion prevents old tenant refetch", async () => {
  const flow = createTaskWriteFlow(first)
  const write = deferred()
  const waiting = flow.submit(() => write.promise, unexpected)
  flow.deactivate()
  write.resolve()
  assert.equal(await waiting, false)
  assert.equal(flow.getSnapshot().detail, first)
})

test("unmount during refetch ignores stale data and cannot trigger state updates", async () => {
  const flow = createTaskWriteFlow(first)
  const read = deferred()
  let notifications = 0
  const unsubscribe = flow.subscribe(() => notifications++)
  const waiting = flow.reload(() => read.promise)
  flow.deactivate()
  unsubscribe()
  const count = notifications
  read.resolve(ok(latest))
  assert.equal(await waiting, false)
  assert.equal(notifications, count)
  assert.equal(flow.getSnapshot().detail, first)
})

test("reactivating an interrupted lifecycle requires reload and ignores old work", async () => {
  const flow = createTaskWriteFlow(first)
  const write = deferred()
  const waiting = flow.submit(() => write.promise, unexpected)
  flow.deactivate()
  flow.activate()
  assert.equal(flow.getSnapshot().phase, "reloadRequired")
  write.resolve()
  await waiting
  assert.equal(await flow.reload(async () => ok(latest)), true)
})

test("known API errors are classified without exposing raw backend messages", () => {
  assert.equal(classifyTaskWriteError({ status: 409, message: "secret" }), "conflict")
  assert.equal(classifyTaskWriteError({ status: 401 }), "denied")
  assert.equal(classifyTaskWriteError({ status: 429 }), "rejected")
  assert.equal(classifyTaskWriteError({ status: 500 }), "uncertain")
})

test("mutation response validation failure is uncertain, not a confirmed write rejection", async () => {
  const flow = createTaskWriteFlow(first)
  await flow.submit(async () => { throw new TypeError("Invalid response field") }, unexpected)
  assert.equal(flow.getSnapshot().reason, "uncertain")
  assert.equal(flow.getSnapshot().phase, "reloadRequired")
})

test("all four detail writes go through the flow and both editors use route-scoped lifetime", async () => {
  const { readFileSync } = await import("node:fs")
  const task = readFileSync(new URL("../src/features/task/pages/TaskDetailPage.jsx", import.meta.url), "utf8")
  const assignment = readFileSync(new URL("../src/features/task/pages/AssignmentDetailPage.jsx", import.meta.url), "utf8")
  for (const action of ["updateTask", "publishTask", "cancelTask"]) {
    assert.ok(task.includes(`submit(() => ${action}.mutateAsync(`))
  }
  assert.ok(assignment.includes("submit(() => updateAssignee.mutateAsync("))
  for (const source of [task, assignment]) {
    assert.match(source, /key=\{JSON\.stringify\(\[context\?\.userId, context\?\.tenantId, \w+Id\]\)\}/)
    assert.match(source, /key=\{state\.revision\}/)
    assert.match(source, /flow\.reload\(query\.refetch\)/)
    assert.match(source, /state\.phase !== "ready" \|\| query\.isError/)
    assert.doesNotMatch(source, /key=\{\x60\$\{[^}]*\.version/)
  }
})

test("detail mutation hooks do not populate detail cache with mutation responses or retry writes", async () => {
  const { readFileSync } = await import("node:fs")
  for (const name of ["useTaskQueries", "useAssignmentQueries"]) {
    const source = readFileSync(new URL(`../src/features/task/hooks/${name}.js`, import.meta.url), "utf8")
    assert.doesNotMatch(source, /setQueryData/)
    assert.match(source, /refetchType: "none"/)
    const mutations = source.match(/return useMutation\(\{/g) ?? []
    const nonRetrying = source.match(/return useMutation\(\{\s*retry: false/g) ?? []
    assert.equal(mutations.length, nonRetrying.length)
    assert.ok(mutations.length)
  }
})
