export function FieldError({ id, message }) {
  if (typeof message !== "string" || !message.trim()) return null

  return (
    <p id={id} role="alert" className="text-sm wrap-anywhere text-destructive">
      {message}
    </p>
  )
}
