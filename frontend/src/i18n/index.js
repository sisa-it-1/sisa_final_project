import i18n from "i18next"
import { initReactI18next } from "react-i18next"
import jaCommon from "./locales/ja/common.json"
import jaCommunity from "./locales/ja/community.json"
import jaDashboard from "./locales/ja/dashboard.json"
import jaErrors from "./locales/ja/errors.json"
import jaLanding from "./locales/ja/landing.json"
import jaNotification from "./locales/ja/notification.json"
import jaReports from "./locales/ja/reports.json"
import jaValidation from "./locales/ja/validation.json"
import koCommon from "./locales/ko/common.json"
import koCommunity from "./locales/ko/community.json"
import koDashboard from "./locales/ko/dashboard.json"
import koErrors from "./locales/ko/errors.json"
import koLanding from "./locales/ko/landing.json"
import koNotification from "./locales/ko/notification.json"
import koReports from "./locales/ko/reports.json"
import koValidation from "./locales/ko/validation.json"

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
