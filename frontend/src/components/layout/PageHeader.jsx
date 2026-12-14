import { cn } from "@/lib/utils"

export function PageHeader({ title, description, actions, className }) {
  return (
    <div className={cn("flex flex-col gap-4 lg:flex-row lg:items-center lg:justify-between", className)}>
      <div className="min-w-0 wrap-anywhere">
        <h1 className="text-2xl font-bold tracking-tight">{title}</h1>
        {description && <p className="mt-2 text-sm leading-6 text-muted-foreground">{description}</p>}
      </div>
      {actions && (
        <div className="flex flex-wrap gap-2 lg:max-w-1/2 lg:shrink-0 lg:justify-end">
          {actions}
        </div>
      )}
    </div>
  )
}
