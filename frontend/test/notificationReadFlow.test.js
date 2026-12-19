import assert from "node:assert/strict"
import { test } from "node:test"
import { QueryClient, QueryObserver } from "@tanstack/react-query"
import { createNotificationApi } from "../src/features/notification/lib/notificationApiContract.js"
import {
  classifyReadError,
  createNotificationReadFlow,
  verifiedNotificationList,
} from "../src/features/notification/lib/notificationReadFlow.js"

const item = (id, readAt = null) => ({ id, assignmentId: "9", reportId: null, eventType: "TASK_ASSIGNED", message: "m", createdAt: "2026-01-01T10:00:00Z", readAt })
const list = (...items) => ({ items, page: 0, size: 20, totalElements: items.length, totalPages: 1 })
const NOW = 1_000
const fresh = data => ({ isSuccess: true, isError: false, error: null, isFetching: false, data, dataUpdatedAt: NOW + 1 })
const stale = data => ({ isSuccess: true, isError: false, error: null, isFetching: false, data, dataUpdatedAt: NOW - 500 })
const flowAt = () => createNotificationReadFlow({ now: () => NOW })
const ok = async () => ({ id: "1", readAt: "2026-01-01T10:05:00Z" })
const unexpected = () => assert.fail("Unexpected call")
function deferred() {
  let resolve
  let reject
  const promise = new Promise((res, rej) => { resolve = res; reject = rej })
  return { promise, resolve, reject }
}

test("a confirmed read reconciles only through a fresh GET and unlocks the flow", async () => {
  const flow = flowAt()
  const options = []
  const done = await flow.submit("1", ok, async option => { options.push(option); return fresh(list(item("1", "2026-01-01T10:05:00Z"))) })
  assert.equal(done, true)
  assert.deepEqual(options, [{ throwOnError: true, cancelRefetch: true }])
  assert.equal(flow.getSnapshot().phase, "idle")
  assert.equal(flow.getSnapshot().notice, "read")
})

test("a refetch error result that still carries cached data is not a reconciliation", async () => {
  const flow = flowAt()
  const cached = list(item("1"))
  const results = [
    { ...fresh(cached), isSuccess: false, isError: true, error: { status: 500 } },
    { ...fresh(cached), error: { status: 500 } },
    { ...fresh(cached), isFetching: true },
    stale(cached),
    { ...fresh(cached), data: undefined },
    undefined,
    null,
  ]
  for (const result of results) {
    const local = flowAt()
    assert.equal(await local.submit("1", ok, async () => result), false)
    assert.equal(local.getSnapshot().phase, "reloadRequired")
    assert.equal(local.getSnapshot().reason, "committed")
    assert.equal(await local.submit("1", unexpected, unexpected), false, "the affected write stays locked")
  }
  assert.equal(flow.getSnapshot().phase, "idle")
})

test("a rejected, cancelled or aborted refetch keeps the write locked", async () => {
  for (const failure of [{ status: 500 }, { kind: "network" }, { kind: "cancelled" }, new Error("CancelledError")]) {
    const flow = flowAt()
    assert.equal(await flow.submit("1", ok, async () => { throw failure }), false)
    assert.equal(flow.getSnapshot().phase, "reloadRequired")
    assert.equal(flow.getSnapshot().reason, "committed")
    assert.equal(await flow.submit("2", unexpected, unexpected), false)
  }
})

test("a committed write with a failed refetch is not reported as a failed write and reload never replays the PATCH", async () => {
  const flow = flowAt()
  let writes = 0
  await flow.submit("1", async () => { writes++; return {} }, async () => { throw { status: 503 } })
  assert.equal(flow.getSnapshot().reason, "committed")
  assert.equal(flow.getSnapshot().rejection, null)
  assert.equal(await flow.reload(async () => fresh(list(item("1", "2026-01-01T10:05:00Z")))), true)
  assert.equal(writes, 1)
  assert.equal(flow.getSnapshot().phase, "idle")
  assert.equal(flow.getSnapshot().notice, "read")
})

test("fresh data that still shows the acknowledged item unread keeps the lock", async () => {
  const flow = flowAt()
  await flow.submit("1", ok, async () => fresh(list(item("1"))))
  assert.equal(flow.getSnapshot().phase, "reloadRequired")
  assert.equal(flow.getSnapshot().reason, "stale")
  assert.equal(await flow.reload(async () => fresh(list(item("1")))), false)
  assert.equal(flow.getSnapshot().phase, "reloadRequired")
  assert.equal(await flow.reload(async () => fresh(list())), true)
  assert.equal(flow.getSnapshot().phase, "idle")
})

test("a malformed successful PATCH response is an uncertain write outcome, not a rejection", async () => {
  for (const body of [{}, { id: "1", readAt: null }, { id: "2", readAt: "2026-01-01T10:00:00" }, null, { id: 2 ** 53, readAt: "2026-01-01T10:00:00" }]) {
    const api = createNotificationApi({ get: unexpected, patch: async () => body })
    const flow = flowAt()
    assert.equal(await flow.submit("1", () => api.markRead("1"), unexpected), false)
    const state = flow.getSnapshot()
    assert.equal(state.phase, "reloadRequired")
    assert.equal(state.reason, "uncertain")
    assert.equal(state.rejection, null)
    assert.equal(await flow.submit("1", unexpected, unexpected), false)
    // Only a confirmed fresh list that still shows the item unread allows another explicit attempt.
    assert.equal(await flow.reload(async () => fresh(list(item("1")))), true)
    assert.equal(flow.getSnapshot().phase, "idle")
  }
})

test("write failures are classified; only a definite non-application is a rejection", () => {
  assert.equal(classifyReadError({ status: 401 }), "denied")
  assert.equal(classifyReadError({ status: 403 }), "denied")
  assert.equal(classifyReadError({ status: 404, code: "NTF_NOT_FOUND" }), "notFound")
  assert.equal(classifyReadError({ status: 409 }), "conflict")
  for (const status of [400, 422, 429]) assert.equal(classifyReadError({ status }), "rejected")
  assert.equal(classifyReadError({ status: null, dispatched: false }), "rejected")
  assert.equal(classifyReadError({ name: "NotificationRequestError" }), "rejected")
  for (const failure of [{ status: 500 }, { status: 503 }, { kind: "network", dispatched: true }, { kind: "timeout", dispatched: true },
    { kind: "cancelled", dispatched: true }, new TypeError("x"), undefined]) {
    assert.equal(classifyReadError(failure), "uncertain")
  }
})

test("a definite rejection unlocks the flow with a visible error and no automatic retry", async () => {
  const flow = flowAt()
  let writes = 0
  await flow.submit("1", async () => { writes++; throw { status: 429 } }, unexpected)
  assert.equal(writes, 1)
  assert.equal(flow.getSnapshot().phase, "idle")
  assert.equal(flow.getSnapshot().rejection.id, "1")
  assert.equal(flow.getSnapshot().rejection.errorKey, "errors.common.tooManyRequests")
})

test("uncertain, not-found and conflict outcomes require a fresh GET and never replay the write", async () => {
  for (const [failure, reason] of [[{ status: 500 }, "uncertain"], [{ kind: "network", dispatched: true }, "uncertain"],
    [{ status: 404, code: "NTF_NOT_FOUND" }, "notFound"], [{ status: 409 }, "conflict"]]) {
    const flow = flowAt()
    let writes = 0
    assert.equal(await flow.submit("1", async () => { writes++; throw failure }, unexpected), false)
    assert.equal(flow.getSnapshot().phase, "reloadRequired")
    assert.equal(flow.getSnapshot().reason, reason)
    assert.equal(await flow.reload(async () => { throw { status: 500 } }), false)
    assert.equal(flow.getSnapshot().phase, "reloadRequired")
    assert.equal(flow.getSnapshot().reason, reason)
    assert.equal(await flow.reload(async () => fresh(list(item("1")))), true)
    assert.equal(flow.getSnapshot().phase, "idle")
    assert.equal(writes, 1)
  }
})

test("repeated and concurrent clicks start exactly one write", async () => {
  const flow = flowAt()
  const gate = deferred()
  let writes = 0
  const first = flow.submit("1", () => { writes++; return gate.promise }, async () => fresh(list(item("1", "2026-01-01T10:05:00Z"))))
  assert.equal(await flow.submit("1", unexpected, unexpected), false)
  assert.equal(await flow.submit("2", unexpected, unexpected), false)
  assert.equal(flow.getSnapshot().phase, "writing")
  gate.resolve({})
  assert.equal(await first, true)
  assert.equal(writes, 1)
})

test("401 or 403 from the write revokes access and blocks all further actions", async () => {
  for (const status of [401, 403]) {
    const flow = flowAt()
    assert.equal(await flow.submit("1", async () => { throw { status } }, unexpected), false)
    assert.equal(flow.getSnapshot().denied, true)
    assert.equal(flow.getSnapshot().phase, "idle")
    assert.equal(await flow.submit("2", unexpected, unexpected), false)
    assert.equal(await flow.reload(unexpected), false)
  }
})

test("401 or 403 from the reconciling refetch also revokes access", async () => {
  for (const status of [401, 403]) {
    const flow = flowAt()
    assert.equal(await flow.submit("1", ok, async () => { throw { status } }), false)
    assert.equal(flow.getSnapshot().denied, true)
    assert.equal(await flow.submit("2", unexpected, unexpected), false)
  }
})

test("revoke() from a failed list GET is sticky and cancels in-flight reconciliation", async () => {
  const flow = flowAt()
  const gate = deferred()
  const pending = flow.submit("1", ok, () => gate.promise)
  await Promise.resolve()
  flow.revoke()
  gate.resolve(fresh(list(item("1", "2026-01-01T10:05:00Z"))))
  assert.equal(await pending, false)
  assert.equal(flow.getSnapshot().denied, true)
  assert.equal(await flow.submit("1", unexpected, unexpected), false)
})

test("a write or refetch finishing after unmount or context change is ignored and starts no GET", async () => {
  const flow = flowAt()
  const gate = deferred()
  let refetches = 0
  const pending = flow.submit("1", () => gate.promise, async () => { refetches++; return fresh(list()) })
  flow.deactivate()
  gate.resolve({})
  assert.equal(await pending, false)
  assert.equal(refetches, 0)
  assert.equal(await flow.submit("1", unexpected, unexpected), false)

  const second = flowAt()
  const refetchGate = deferred()
  const running = second.submit("1", ok, () => refetchGate.promise)
  await Promise.resolve()
  second.deactivate()
  const before = second.getSnapshot()
  refetchGate.resolve(fresh(list(item("1", "2026-01-01T10:05:00Z"))))
  assert.equal(await running, false)
  assert.equal(second.getSnapshot(), before, "late results never change state")
})

test("an interrupted lifecycle (StrictMode resubscribe) demands a fresh GET instead of replaying", async () => {
  const flow = flowAt()
  const gate = deferred()
  const pending = flow.submit("1", () => gate.promise, unexpected)
  flow.deactivate()
  flow.activate()
  assert.equal(flow.getSnapshot().phase, "reloadRequired")
  assert.equal(flow.getSnapshot().reason, "uncertain")
  gate.resolve({})
  assert.equal(await pending, false)
})

test("verifiedNotificationList accepts only a successful fetch finished after the write", () => {
  assert.equal(verifiedNotificationList(fresh(list()), NOW).items.length, 0)
  assert.throws(() => verifiedNotificationList(stale(list()), NOW))
})

// Real TanStack Query behavior: refetch with throwOnError after the PATCH.
test("real QueryObserver: a failing refetch keeps the write locked and a later success unlocks it", async () => {
  const client = new QueryClient()
  let mode = "ok"
  let body = list(item("1"))
  const observer = new QueryObserver(client, {
    queryKey: ["notifications", "1", "7", "list", { page: 0 }],
    retry: false,
    queryFn: async () => {
      if (mode === "fail") throw { status: 500 }
      if (mode === "denied") throw { status: 403 }
      return body
    },
  })
  const unsubscribe = observer.subscribe(() => {}) // useQuery keeps the observer subscribed
  await observer.refetch({ throwOnError: true })
  assert.equal(observer.getCurrentResult().data.items[0].readAt, null)

  await new Promise(resolve => setTimeout(resolve, 5))
  const flow = createNotificationReadFlow()
  mode = "fail"
  assert.equal(await flow.submit("1", ok, options => observer.refetch(options)), false)
  assert.equal(observer.getCurrentResult().isError, true)
  assert.ok(observer.getCurrentResult().data, "the cache still holds old data")
  assert.equal(flow.getSnapshot().phase, "reloadRequired")
  assert.equal(await flow.submit("1", unexpected, unexpected), false)

  mode = "ok"
  body = list(item("1", "2026-01-01T10:05:00Z"))
  assert.equal(await flow.reload(options => observer.refetch(options)), true)
  assert.equal(flow.getSnapshot().phase, "idle")

  mode = "denied"
  const second = createNotificationReadFlow()
  assert.equal(await second.submit("1", ok, options => observer.refetch(options)), false)
  assert.equal(second.getSnapshot().denied, true)
  unsubscribe()
  client.clear()
})

// The affected item may be gone (unread filter, emptied or recovered page): the lock must still end.
test("a fresh page without the affected notification unlocks the flow, including an empty page", async () => {
  for (const data of [list(), list(item("2")), { items: [], page: 1, size: 20, totalElements: 20, totalPages: 1 }]) {
    const flow = flowAt()
    await flow.submit("1", ok, async () => { throw { status: 500 } })
    assert.equal(flow.getSnapshot().phase, "reloadRequired")
    assert.equal(await flow.reload(async () => fresh(data)), true)
    assert.equal(flow.getSnapshot().phase, "idle")
    assert.equal(await flow.submit("2", ok, async () => fresh(list())), true)
  }
})

test("a reload that races a page change cannot confirm and can always be repeated until a fresh page arrives", async () => {
  const flow = flowAt()
  await flow.submit("1", ok, async () => { throw { status: 500 } })
  // The observer switched to a new key mid-flight and is still fetching it.
  assert.equal(await flow.reload(async () => ({ ...fresh(list()), isFetching: true })), false)
  assert.equal(flow.getSnapshot().phase, "reloadRequired")
  assert.equal(flow.getSnapshot().reason, "committed")
  assert.equal(await flow.reload(async () => fresh(list())), true)
  assert.equal(flow.getSnapshot().phase, "idle")
})

test("a mismatched list response (page, size or filter) never reconciles a write", async () => {
  const response = (id, readAt) => ({ items: [{ id, assignmentId: "9", reportId: null, eventType: "TASK_ASSIGNED", message: "m", createdAt: "2026-01-01T10:00:00", readAt }],
    page: 0, size: 20, totalElements: 1, totalPages: 1 })
  const request = { unreadOnly: true, page: 1, size: 20 }
  const reconcileWith = body => async () => {
    const api = createNotificationApi({ get: async () => body, patch: unexpected })
    return fresh(await api.getNotifications(request))
  }
  for (const body of [response(5, null), { ...response(5, null), page: 1, size: 10 }, { ...response(5, "2026-01-01T10:05:00"), page: 1 }]) {
    const flow = flowAt()
    assert.equal(await flow.submit("1", ok, reconcileWith(body)), false)
    assert.equal(flow.getSnapshot().phase, "reloadRequired")
    assert.equal(flow.getSnapshot().reason, "committed")
    assert.equal(await flow.submit("2", unexpected, unexpected), false)
  }
  const good = flowAt()
  assert.equal(await good.submit("1", ok, reconcileWith({ ...response(5, null), page: 1 })), true)
})
