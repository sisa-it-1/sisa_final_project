import { useTranslation } from "react-i18next"
import { Button } from "@/components/ui/button"
import { languages } from "@/i18n"

export function LanguageSwitcher() {
  const { t, i18n } = useTranslation()

  return (
    <div
      role="group"
      aria-label={t("common.language")}
      className="absolute top-4 right-4 flex gap-1 rounded-xl border bg-background p-1 sm:top-6 sm:right-6"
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
