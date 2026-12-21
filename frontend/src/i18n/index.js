import i18n from "i18next"
import { initReactI18next } from "react-i18next"
import jaCommon from "./locales/ja/common.json" with { type: "json" }
import jaCommunity from "./locales/ja/community.json" with { type: "json" }
import jaDashboard from "./locales/ja/dashboard.json" with { type: "json" }
import jaErrors from "./locales/ja/errors.json" with { type: "json" }
import jaLanding from "./locales/ja/landing.json" with { type: "json" }
import jaNotification from "./locales/ja/notification.json" with { type: "json" }
import jaReports from "./locales/ja/reports.json" with { type: "json" }
import jaValidation from "./locales/ja/validation.json" with { type: "json" }
import koCommon from "./locales/ko/common.json" with { type: "json" }
import koCommunity from "./locales/ko/community.json" with { type: "json" }
import koDashboard from "./locales/ko/dashboard.json" with { type: "json" }
import koErrors from "./locales/ko/errors.json" with { type: "json" }
import koLanding from "./locales/ko/landing.json" with { type: "json" }
import koNotification from "./locales/ko/notification.json" with { type: "json" }
import koReports from "./locales/ko/reports.json" with { type: "json" }
import koValidation from "./locales/ko/validation.json" with { type: "json" }

const storageKey = "tsunagu-work.language"
const defaultLanguage = "ja"
export const languages = ["ja", "ko"]

function readLanguage() {
  try {
    const saved = localStorage.getItem(storageKey)
    return languages.includes(saved) ? saved : defaultLanguage
  } catch {
    return defaultLanguage
  }
}

const initialLanguage = readLanguage()
document.documentElement.lang = initialLanguage

export const i18nReady = i18n.use(initReactI18next).init({
  resources: {
    ja: { translation: { ...jaCommon, ...jaCommunity, ...jaDashboard, ...jaLanding, ...jaNotification, ...jaReports, errors: jaErrors, validation: jaValidation } },
    ko: { translation: { ...koCommon, ...koCommunity, ...koDashboard, ...koLanding, ...koNotification, ...koReports, errors: koErrors, validation: koValidation } },
  },
  lng: initialLanguage,
  supportedLngs: languages,
  fallbackLng: defaultLanguage,
  interpolation: { escapeValue: false },
})

i18n.on("languageChanged", language => {
  if (!languages.includes(language)) return

  document.documentElement.lang = language
  try {
    localStorage.setItem(storageKey, language)
  } catch {
    // The current language still works when browser storage is unavailable.
  }
})

export default i18n
