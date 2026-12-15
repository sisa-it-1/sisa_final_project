import { useState } from "react"
import { useTranslation } from "react-i18next"
import { Eye, EyeOff } from "lucide-react"
import { Input } from "@/components/ui/input"
import { Button } from "@/components/ui/button"
import { cn } from "@/lib/utils"

export function PasswordInput({ label, className, ...props }) {
  const { t } = useTranslation()
  const [visible, setVisible] = useState(false)
  const Icon = visible ? EyeOff : Eye

  return (
    <div className="relative min-w-0">
      <Input
        autoCapitalize="none"
        autoCorrect="off"
        spellCheck={false}
        {...props}
        type={visible ? "text" : "password"}
        className={cn("h-11 pr-12", className)}
      />
      <Button
        type="button"
        variant="ghost"
        size="icon"
        className="absolute inset-y-0 right-0 size-11 text-muted-foreground focus-visible:-outline-offset-2"
        aria-label={t(visible ? "password.hide" : "password.show", { label })}
        disabled={props.disabled || props.readOnly}
        onClick={() => setVisible(value => !value)}
      >
        <Icon aria-hidden="true" className="size-5" />
      </Button>
    </div>
  )
}
