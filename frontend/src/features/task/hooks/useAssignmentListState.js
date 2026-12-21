import { useState } from "react"
import { useSearchParams } from "react-router"
import { assignmentListSearch, parseAssignmentListSearch } from "../lib/taskListState.js"

// Assignment list state: the branch and status filters live in the URL (direct links, reload and
// browser back/forward), the page lives in memory and returns to the first page whenever the
// filter changes. Only branchId and status are read; the company never comes from the URL.
export function useAssignmentListState() {
  const [searchParams, setSearchParams] = useSearchParams()
  const parsed = parseAssignmentListSearch(searchParams)
  const filter = parsed.filter ?? { branchId: "", status: "" }
  const filterKey = parsed.filter ? JSON.stringify([filter.branchId, filter.status]) : null
  const [paging, setPaging] = useState({ filterKey, page: 0 })
  const page = paging.filterKey === filterKey ? paging.page : 0
  const list = { branchId: filter.branchId, status: filter.status, page }

  function setList(update) {
    const next = typeof update === "function" ? update(list) : update
    if (next.branchId !== list.branchId || next.status !== list.status) {
      // A new history entry, so the browser back button restores the previous filter.
      setSearchParams(assignmentListSearch(next))
      setPaging({ filterKey: JSON.stringify([next.branchId, next.status]), page: 0 })
    } else if (next.page !== list.page) {
      setPaging({ filterKey, page: next.page })
    }
  }

  // Leaves an invalid URL without guessing what it meant: back to the unfiltered list.
  function resetFilters() {
    setSearchParams("")
    setPaging({ filterKey: JSON.stringify(["", ""]), page: 0 })
  }

  return { list, setList, invalidFilters: parsed.invalid, resetFilters }
}
