import { cn } from "@/lib/utils"

function Textarea({
  className,
  ...props
}) {
  return (
    <textarea
      data-slot="textarea"
      className={cn(
        "flex field-sizing-content min-h-16 py-2 w-full min-w-0 rounded-md border border-input bg-card px-3 text-base shadow-xs placeholder:text-muted-foreground md:text-sm",
        "selection:bg-primary selection:text-primary-foreground read-only:bg-muted disabled:cursor-not-allowed disabled:bg-muted disabled:opacity-60",
        "focus-visible:border-ring aria-invalid:border-destructive",
        className
      )}
      {...props}
    />
  )
}

export { Textarea }
