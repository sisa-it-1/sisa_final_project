
import { z } from "zod"
import { ApiError, normalizeApiError } from "../../../api/errors.js"

const key = "tsunagu-work.auth.control"
const lockName = "tsunagu-work.auth"

const schema = z.strictObject({
  version: z.literal(1),
  epoch: z.uuidv4(),
  revision: z.number().int().positive(),
  operation: z.uuidv4(),
  kind: z.enum(["login", "refresh", "logout", "context"]),
  state: z.enum(["pending", "ready", "blocked", "uncertain"]),
}).refine(record =>
  record.operation !== record.epoch &&
  (record.kind !== "logout" || record.state !== "ready")
)

function follows(previous, next) {
  if (!previous) return true
  if (!next || next.revision < previous.revision) return false
  if (next.revision === previous.revision) {
    return JSON.stringify(next) === JSON.stringify(previous)
  }
  if (previous.state === "uncertain") return false
  if (next.epoch !== previous.epoch) {
    return next.operation !== previous.operation
  }
  if (previous.state === "blocked") return false
  if (next.operation === previous.operation) {
    return next.kind === previous.kind &&
      next.state !== "pending" &&
      (previous.state === "pending" ||
        (previous.state === "ready" && next.state === "blocked"))
  }

  // Intermediate rotations can be missed, but a logout epoch cannot rotate.
  return previous.kind !== "logout" && next.kind === "refresh"
}

function matchesLogoutTarget(expected, current) {
  if (!expected || expected.epoch !== current?.epoch || expected.kind === "logout") {
    return false
  }

  // A login interrupted before local verification is bound to its exact operation.
  if (expected.kind === "login" && expected.state === "pending") {
    return expected.operation === current.operation
  }

  return expected.operation === current.operation || current.kind === "refresh"
}

function denied() {
  return new ApiError("authentication")
}

// Only recognized, completed rejections are recoverable after dispatch.
// In particular, a generic 5xx or a client timeout says nothing about rotation.
function knownRejection({ status, code }, kind) {
  return (
    (status === 401 && kind === "login" && code === "AUTH_LOGIN_FAILED") ||
    (status === 401 && kind === "refresh" && code === "AUTH_REFRESH_TOKEN_INVALID") ||
    (status === 400 && kind === "login" && code === "COMMON_VALIDATION_FAILED") ||
    (status === 403 && code === "SECURITY_ACCESS_DENIED") ||
    (status === 429 && code === "AUTH_RATE_LIMIT_EXCEEDED") ||
    (status === 503 && code === "AUTH_RATE_LIMIT_UNAVAILABLE")
  )
}

export function createAuthSessionControl({ browser, origin }, invalidate) {
  const locks = browser.navigator?.locks
  const storage = browser.localStorage

  if (
    !origin ||
    origin === "null" ||
    browser.location?.origin !== origin ||
    !browser.isSecureContext ||
    typeof locks?.request !== "function" ||
    typeof storage?.setItem !== "function" ||
    typeof browser.crypto?.randomUUID !== "function" ||
    typeof browser.addEventListener !== "function" ||
    typeof browser.removeEventListener !== "function"
  ) {
    throw denied()
  }

  let channel
  let closed = false
  let broken = false
  let busy = false
  let holding = false
  let seen = null
  let inspection

  const inspectionController = new AbortController()

  function read() {
    if (broken) throw denied()

    try {
      const raw = storage.getItem(key)
      const next = raw === null ? null : schema.parse(JSON.parse(raw))

      if (!follows(seen, next)) throw denied()

      return next
    } catch {
      broken = true
      throw denied()
    }
  }

  // Observations never authorize a mutation. Only the lock holder can do that.
  function observe() {
    const next = read()

    if (next?.revision !== seen?.revision) {
      const previous = seen
      seen = next

      if (
        next.epoch !== previous?.epoch ||
        next.state === "blocked" ||
        next.state === "uncertain"
      ) {
        invalidate()
      }
    }

    return seen
  }

  function inspectLogout() {
    const pending = seen
    const { signal } = inspectionController

    if (
      signal.aborted ||
      broken ||
      pending?.kind !== "logout" ||
      pending.state !== "pending" ||
      inspection?.pending === pending
    ) {
      return
    }

    // Queue behind the writer without starting an authentication transaction.
    // A live holder may finish even if its final notification never arrives.
    const task = { pending }
    inspection = task

    task.promise = Promise.resolve()
      .then(() => {
        if (signal.aborted || broken || seen !== pending) return

        return locks.request(
          lockName,
          { mode: "exclusive", signal },
          () => {
            if (signal.aborted || broken || seen !== pending) return

            const current = observe()

            if (
              signal.aborted ||
              current.epoch !== pending.epoch ||
              current.operation !== pending.operation ||
              current.revision !== pending.revision ||
              current.state !== "pending"
            ) {
              return
            }

            write(
              {
                ...current,
                state: "uncertain",
                revision: current.revision + 1,
              },
              signal
            )

            notifyInspection()
          }
        )
      })
      .catch(() => {
        if (signal.aborted || seen !== pending) return

        broken = true
        notifyInspection()
      })
      .finally(() => {
        if (inspection !== task) return

        inspection = null

        // The lock-time read may be the only notification of another pending logout.
        if (seen !== pending) inspectLogout()
      })
  }

  async function whenInspected() {
    // A settling inspection can hand off to a new target before its promise resolves.
    while (inspection) {
      await inspection.promise
    }
  }

  function notifyInspection() {
    try {
      invalidate()
    } catch {
      // The owner has retired the session. A subscriber cannot reject the background task.
    }
  }

  function reconcile() {
    if (closed || broken) return

    try {
      // Never rebase a transaction on another writer's record.
      if (holding) {
        unchanged()
      } else {
        observe()
        inspectLogout()
      }
    } catch {
      invalidate()
    }
  }

  function onStorage(event) {
    if (event.key === key || event.key === null) {
      reconcile()
    }
  }

  seen = read()
  browser.addEventListener("storage", onStorage)

  try {
    channel = new browser.BroadcastChannel(key)
    channel.onmessage = event => {
      if (event.data === "changed") reconcile()
    }
  } catch {
    // Storage events and mandatory lock-time reads remain available.
    channel = null
  }

  function unchanged() {
    if (read()?.revision !== seen?.revision) {
      broken = true
      throw denied()
    }
  }

  // All writes and their read-back checks run inside the exclusive lock.
  function write(record, signal) {
    unchanged()
    signal?.throwIfAborted()

    try {
      const value = JSON.stringify(schema.parse(record))

      storage.setItem(key, value)

      if (storage.getItem(key) !== value) {
        throw denied()
      }

      seen = record
    } catch {
      broken = true
      throw denied()
    }

    try {
      channel?.postMessage("changed")
    } catch {
      // A failed advisory notification cannot change the transaction outcome.
    }
  }

  async function perform(kind, signal, work, fail, expected) {
    const check = () => {
      if (closed || signal?.aborted) {
        throw new ApiError("cancelled")
      }

      if (broken) throw denied()
    }

    let pending
    let dispatched = false
    let received = false

    try {
      check()

      const current = observe()

      if (kind === "logout" && !matchesLogoutTarget(expected, current)) {
        // Never repair or terminate a replacement session on behalf of an old owner.
        throw new ApiError("cancelled")
      }

      if (
        kind === "context" &&
        (
          !matchesLogoutTarget(expected, current) ||
          expected.state !== "ready" ||
          current?.state !== "ready"
        )
      ) {
        // A tenant switch may only target the exact ready session that initiated it.
        throw new ApiError("cancelled")
      }

      if (current?.state === "pending") {
        // A previous holder left without completing its mutation.
        try {
          write(
            {
              ...current,
              state: "uncertain",
              revision: current.revision + 1,
            },
            inspectionController.signal
          )
        } finally {
          // observe() may already have retired the caller's generation.
          if (current.kind === "logout") {
            notifyInspection()
          }
        }

        throw denied()
      }

      check()

      if (
        current?.epoch !== expected?.epoch ||
        (
          kind !== "logout" &&
          expected?.state === "pending" &&
          expected.kind === "login"
        )
      ) {
        throw new ApiError("cancelled")
      }

      if (
        current?.state === "uncertain" ||
        (
          (kind === "refresh" || kind === "context") &&
          current?.state !== "ready"
        )
      ) {
        throw denied()
      }

      const beforePost = () => {
        check()
        unchanged()
        dispatched = true
      }

      if (kind === "csrf") {
        const result = await work({ beforePost })

        check()
        unchanged()

        return result
      }

      // Logout retires the captured epoch, including queued work in other tabs.
      // Only rotation retains an epoch. A cancelled rotation may already be blocked.
      pending = {
        version: 1,
        // Refresh retains its epoch; login, logout and context changes create a new one.
        epoch: kind === "refresh"
          ? current.epoch
          : browser.crypto.randomUUID(),
        revision: (current?.revision ?? 0) + 1,
        operation: browser.crypto.randomUUID(),
        kind,
        state: "pending",
      }

      write(pending)

      const commit = await work({
        beforePost,
        received() {
          received = true
        },
      })

      check()

      if (!received || !dispatched || seen !== pending) {
        throw denied()
      }

      write({
        ...pending,
        state: kind === "logout" ? "blocked" : "ready",
        revision: pending.revision + 1,
      })

      check()

      if (kind !== "logout") {
        return commit()
      }
    } catch (error) {
      const failure = normalizeApiError(error)

      if (pending && !broken && seen?.operation === pending.operation) {
        const unknown =
          dispatched &&
          !received &&
          !knownRejection(failure, kind)

        try {
          write({
            ...pending,
            state: unknown ? "uncertain" : "blocked",
            revision: seen.revision + 1,
          })
        } catch {
          // Keep the original error. Never retry a failed persistence operation.
        }
      }

      if (
        kind !== "csrf" ||
        broken ||
        seen?.state === "uncertain"
      ) {
        fail()
      }

      throw failure
    }
  }

  async function run(kind, signal, work, fail, expected = seen) {
    if (closed || signal?.aborted) {
      throw new ApiError("cancelled")
    }

    if (broken) throw denied()
    if (busy) throw new ApiError("busy")

    busy = true
    let acquired = false

    try {
      return await locks.request(
        lockName,
        { mode: "exclusive", signal },
        async () => {
          acquired = true
          holding = true

          try {
            return await perform(kind, signal, work, fail, expected)
          } finally {
            holding = false
          }
        }
      )
    } catch (error) {
      if (!acquired && signal?.aborted) {
        throw new ApiError("cancelled")
      }

      if (!acquired) {
        broken = true
        fail()
      }

      throw normalizeApiError(error)
    } finally {
      busy = false
    }
  }

  function dispose() {
    if (closed) return

    closed = true
    inspectionController.abort()

    browser.removeEventListener("storage", onStorage)

    if (channel) {
      channel.onmessage = null
      channel.close()
    }
  }

  return {
    run,
    reconcile,
    dispose,
    whenInspected,
    cancelInspections: () => inspectionController.abort(),
    capture: () => seen && Object.freeze({ ...seen }),
    get status() {
      return broken || closed ? "unavailable" : seen?.state ?? "missing"
    },
  }
}
