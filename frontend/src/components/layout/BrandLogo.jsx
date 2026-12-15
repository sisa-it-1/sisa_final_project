import { Link2 } from "lucide-react"
import { cn } from "@/lib/utils"

export function BrandLogo({ className }) {
  return (
    <span className={cn("inline-flex items-center gap-2 text-lg font-bold tracking-tight whitespace-nowrap sm:text-xl", className)}>
      <span className="rounded-lg bg-primary p-1.5 text-primary-foreground sm:p-2">
        <Link2 aria-hidden="true" className="size-5 -rotate-45" />
      </span>
      Tsunagu-Work
    </span>
  )
}
