import { useTranslation } from "react-i18next"
import { Button } from "@/components/ui/button"
import { cn } from "@/lib/utils"
import { languages } from "@/i18n"

export function LanguageSwitcher({ className }) {
  const { t, i18n } = useTranslation()

  return (
    <div
      role="group"
      aria-label={t("common.language")}
      className={cn("inline-flex w-fit gap-1 rounded-xl border bg-background p-1", className)}
    >
      {languages.map(language => {
        const selected = i18n.resolvedLanguage === language
        return (
          <Button
            key={language}
            type="button"
            lang={language}
            aria-pressed={selected}
            className="transition-none"
            variant={selected ? "default" : "ghost"}
            onClick={() => {
              if (!selected) i18n.changeLanguage(language)
            }}
          >
            {t("common.languageName", { lng: language })}
          </Button>
        )
      })}
    </div>
  )
}
