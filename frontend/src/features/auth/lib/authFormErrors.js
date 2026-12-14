import { setServerErrors } from "@/lib/formErrors"

// Keep translation keys in form state and focus only the first mapped field.
export function setAuthValidationErrors(error, setError, serverFields) {
  let focused = false
  setServerErrors(error, (name, issue) => {
    if (name === "root.server") {
      setError(name, issue)
    } else {
      setError(name, { ...issue, message: "validation.invalid" }, { shouldFocus: !focused })
      focused = true
    }
  }, serverFields, key => key)
}
