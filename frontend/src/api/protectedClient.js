import axios from "axios"
import { withCsrfToken } from "../features/auth/lib/csrfToken.js"
import { requireAccessToken } from "../features/auth/lib/accessToken.js"
import { transportPolicy } from "./client.js"
import { ApiError, normalizeApiError } from "./errors.js"

// 기존 JSON 응답 검증
function parseJsonResponse(text, headers, status) {
  if (status === 204) return null

  try {
    if (!/^application\/(?:problem\+)?json(?:;|$)/i.test(headers.get("content-type"))) {
      throw new ApiError("invalidResponse")
    }

    const data = JSON.parse(text)

    if (status >= 400 && data?.status !== undefined && data.status !== status) return null

    return data
  } catch {
    if (status >= 400) return null

    throw new ApiError("invalidResponse")
  }
}

// 사진 조회 응답을 이미지 데이터로 변환
function parsePhotoResponse(data, headers, status) {
  // 서버에서 오류가 발생하면 기존 JSON 오류 처리 사용
  if (status >= 400) {
    const text = data instanceof ArrayBuffer
      ? new TextDecoder().decode(data)
      : ""

    return parseJsonResponse(text, headers, status)
  }

  const type = headers.get("content-type")?.split(";")[0].trim().toLowerCase()

  // JPEG, PNG 형식의 이미지 응답만 허용
  if (
    !["image/jpeg", "image/png"].includes(type) ||
    !(data instanceof ArrayBuffer) ||
    data.byteLength === 0
  ) {
    throw new ApiError("invalidResponse")
  }

  return new Blob([data], { type })
}

const transport = axios.create({
  ...transportPolicy,
  headers: { Accept: "application/json, application/problem+json" },
  transformResponse: parseJsonResponse,
})

function validate(condition) {
  if (!condition) throw new ApiError("validation")
}

function endpoint(method, path) {
  validate(["get", "post", "put", "patch", "delete"].includes(method))
  validate(typeof path === "string" && /^(\/[a-zA-Z0-9_-]+)+$/.test(path))
  validate(!/^\/(api|auth|health|actuator|public)(\/|$)/i.test(path))
}

// Snapshot only plain, enumerable data. Reject accessors and conversion hooks.
function entries(value) {
  validate(value && typeof value === "object" &&
    [Object.prototype, null].includes(Object.getPrototypeOf(value)))
  return Reflect.ownKeys(value).map(key => {
    const property = Object.getOwnPropertyDescriptor(value, key)
    validate(typeof key === "string" && property.enumerable && Object.hasOwn(property, "value"))
    return [key, property.value]
  })
}

function scalar(value) {
  return typeof value === "string" || typeof value === "boolean" || Number.isFinite(value)
}

function queryString(params) {
  if (params === undefined) return ""
  const query = new URLSearchParams()
  for (const [name, value] of entries(params)) {
    validate(/^[a-zA-Z][\w-]*$/.test(name) && scalar(value))
    validate(!/token|authorization|bearer|cookie|csrf|password|credentials/i.test(name.replace(/[-_]/g, "")))
    validate(!/\p{Cc}|\bbearer\s|[\w-]+\.[\w-]+\.[\w-]+/iu.test(value))
    query.append(name, value)
  }
  return query.size ? "?" + query.toString() : ""
}

function json(value, depth = 0) {
  if (value === null || scalar(value)) return value
  validate(depth < 32)
  if (Array.isArray(value)) {
    validate(Reflect.ownKeys(value).length === value.length + 1)
    return Array.from({ length: value.length }, (_, index) => {
      const item = Object.getOwnPropertyDescriptor(value, index)
      validate(item?.enumerable && Object.hasOwn(item, "value"))
      return json(item.value, depth + 1)
    })
  }
  return Object.fromEntries(entries(value).map(([key, item]) => [key, json(item, depth + 1)]))
}

function snapshot(method, args) {
  const body = ["post", "put", "patch"].includes(method)
  const [path] = args
  endpoint(method, path)
  validate(args.length <= (body ? 3 : 2))
  const options = args[body ? 2 : 1]
  const allowed = ["signal"]
  if (method === "get" || method === "delete") allowed.push("params")
  if (method === "get") allowed.push("replay")
  const fields = options === undefined ? [] : entries(options)
  validate(fields.every(([name]) => allowed.includes(name)))
  const { signal, params, replay } = Object.assign(Object.create(null), Object.fromEntries(fields))
  validate(signal === undefined || signal instanceof AbortSignal)
  validate(replay === undefined || typeof replay === "boolean")
  if (signal?.aborted) throw new ApiError("cancelled")
  if (body) validate(args[1] && typeof args[1] === "object")
  // 업무 보고 사진 업로드 경로인지 확인
  const photoUpload = method === "post" &&
    /^\/assignments\/[1-9]\d{0,18}\/attachments$/.test(path)

  let data

  if (photoUpload) {
    // 업로드할 사진이 File 객체인지 검증
    validate(args[1] instanceof File)

    // 백엔드의 @RequestPart("file")과 이름을 일치시킴
    data = new FormData()
    data.append("file", args[1])
  } else if (body) {
    // 일반 API는 기존 JSON 전송 방식 유지
    data = JSON.stringify(json(args[1]))
  }
  return {
    method, path, query: queryString(params), data, replay, dispatched: false,
    signal: signal && AbortSignal.any([signal]),
  }
}

// A caller may leave a shared renewal without cancelling the owner's rotation.
async function waitFor(promise, signal) {
  if (!signal) return promise
  if (signal.aborted) throw new ApiError("cancelled")
  let cancel
  try {
    return await new Promise((resolve, reject) => {
      cancel = () => reject(new ApiError("cancelled"))
      signal.addEventListener("abort", cancel, { once: true })
      promise.then(resolve, reject)
    })
  } finally {
    signal.removeEventListener("abort", cancel)
  }
}

export function createProtectedClient({ capture, current, prepare, mutate }) {
  let queue = Promise.resolve()

  async function dispatch(operation, csrf) {
    const { method, path, query, data, signal } = operation
    endpoint(method, path)
    validate((method === "get") === !csrf)
    const headers = {}
    // JSON 요청에만 Content-Type을 지정한다.
    if (typeof data === "string") headers["Content-Type"] = "application/json"
    if (csrf) headers[csrf.headerName] = csrf.token
    const { accessToken } = requireAccessToken(current(operation))
    headers.Authorization = "Bearer " + accessToken
    operation.dispatched = true
    try {
      // 사진 조회 경로인지 확인
      const photoRead = method === "get" &&
        /^\/attachments\/[1-9]\d{0,18}\/content$/.test(path)

      if (photoRead) {
        headers.Accept = "image/jpeg, image/png, application/json, application/problem+json"
      }

      // 사진 조회의 경우 바이너리 데이터로 응답받는다.
      const response = await transport.request({
        method,
        url: path + query,
        headers,
        data,
        signal,
        ...(photoRead && {
          responseType: "arraybuffer",
          transformResponse: parsePhotoResponse,
        }),
      })
      return response.data
    } catch (error) {
      const failure = normalizeApiError(error)
      if (operation.replay && failure.status === 401 && failure.code === "AUTH_ACCESS_TOKEN_INVALID") {
        operation.rejectedToken = accessToken
      }
      throw failure
    } finally {
      current(operation)
    }
  }

  // Only the coordinator calls this function, inside its exclusive CSRF operation.
  function sendMutation(operation, transaction) {
    requireAccessToken(current(operation))
    return withCsrfToken(undefined, csrf => {
      transaction.beforePost()
      return dispatch(operation, csrf)
    })
  }

  async function request(method, args) {
    let operation
    let release
    let renewalFailure
    try {
      operation = snapshot(method, args)
      operation.generation = capture(operation.signal)
      if (method !== "get") {
        // A cancelled waiter must not let the next mutation overtake the holder.
        const previous = queue
        const done = new Promise(resolve => { release = resolve })
        queue = previous.then(() => done)
        await waitFor(previous, operation.signal)
      }

      try {
        const preflight = prepare(operation)
        if (preflight) {
          renewalFailure = await waitFor(preflight, operation.signal)
          current(operation, renewalFailure)
        }
        if (method !== "get") return await mutate(operation)
        try {
          return await dispatch(operation)
        } catch (error) {
          if (!operation.rejectedToken) throw error
        }

        // The second dispatch has no recovery handler, even for another 401.
        operation.replay = false
        const recovery = prepare(operation, operation.rejectedToken)
        if (recovery) {
          renewalFailure = await waitFor(recovery, operation.signal)
          current(operation, renewalFailure)
        }
        return await dispatch(operation)
      } finally {
        current(operation, renewalFailure)
      }
    } catch (error) {
      const failure = normalizeApiError(error)
      if (method === "get") throw failure
      const result = new ApiError(failure.kind, failure)
      result.dispatched = operation?.dispatched ?? false
      throw result
    } finally {
      release?.()
    }
  }

  const api = Object.freeze({
    get: (...args) => request("get", args),
    post: (...args) => request("post", args),
    put: (...args) => request("put", args),
    patch: (...args) => request("patch", args),
    delete: (...args) => request("delete", args),
  })
  return { api, sendMutation }
}
