import { ArrowRight, Building2, ClipboardCheck, LayoutDashboard, ListTodo, MessageSquare, Store, UsersRound } from "lucide-react"
import { useTranslation } from "react-i18next"
import { Link } from "react-router"
import { LanguageSwitcher } from "@/components/common/LanguageSwitcher"
import { LoadingState } from "@/components/common/LoadingState"
import { BrandLogo } from "@/components/layout/BrandLogo"
import { useAuth } from "@/features/auth/hooks/useAuth"
import { TranslationPreview, Workflow } from "@/features/landing/LandingPreviews"
import "@/features/landing/landing.css"

const progressRows = [
  ["inspection", "east", "APPROVED"],
  ["inventory", "west", "IN_REVIEW"],
  ["display", "central", "ASSIGNED"],
]
const organizationLevels = [
  { key: "headquarters", Icon: Building2 },
  { key: "branch", Icon: Store },
  { key: "employees", Icon: UsersRound },
]

export default function HomePage() {
  const { t } = useTranslation()
  const { status, user, notice, logoutNotice, recoverable } = useAuth()
  const waiting = status === "initializing" || status === "loggingOut" || (status === "refreshing" && !user)
  const canEnter = !waiting && status !== "unavailable"
  const primaryTo = user ? "/app" : "/signup"
  const primaryLabel = t(user ? "landing.nav.enter" : "landing.nav.create")

  return (
    <div className="landing">
      <header className="landing-header">
        <div className="landing-wrap landing-header-inner">
          <Link to="/" aria-label={t("layout.home")} className="landing-brand">
            <BrandLogo />
          </Link>
          <nav className="landing-nav" aria-label={t("layout.navigation")}>
            <a href="#features">{t("landing.nav.features")}</a>
            <a href="#workflow">{t("landing.nav.workflow")}</a>
          </nav>
          <div className="landing-header-actions">
            <LanguageSwitcher className="landing-language" />
            {canEnter && (
              <Link className="landing-header-login" to={user ? "/app" : "/login"}>
                {t(user ? "landing.nav.enter" : "login.title")}
                <ArrowRight aria-hidden="true" />
              </Link>
            )}
          </div>
        </div>
      </header>

      <main id="main-content" tabIndex={-1}>
        <section className="landing-wrap landing-hero" aria-labelledby="landing-title">
          <div className="landing-hero-copy">
            <p className="landing-eyebrow">{t("landing.hero.category")}</p>
            <h1 id="landing-title">
              {t("landing.hero.lineOne")}<br />
              {t("landing.hero.lineTwo")}
            </h1>
            <p className="landing-intro">{t("landing.hero.description")}</p>
            <div className="landing-actions">
              {status === "unavailable" && <p role="alert">{t(recoverable ? "auth.recovery.cause" : notice)}</p>}
              {status === "unavailable" && recoverable && (
                <Link className="landing-button landing-button-secondary" to="/login">{t("auth.recovery.open")}</Link>
              )}
              {waiting && (
                <LoadingState
                  className="landing-auth-loading"
                  message={t({
                    initializing: "auth.restoring",
                    refreshing: "auth.renewing",
                    loggingOut: logoutNotice ?? "auth.loggingOut",
                  }[status])}
                />
              )}
              {canEnter && (
                <>
                  <Link className="landing-button" to={primaryTo}>
                    {primaryLabel}
                    <ArrowRight aria-hidden="true" />
                  </Link>
                  {!user && <Link className="landing-button landing-button-secondary" to="/login">{t("login.title")}</Link>}
                </>
              )}
            </div>
          </div>
          <figure className="landing-product">
            <figcaption className="landing-product-bar">
              <span>{t("landing.preview.taskDetail")}</span>
              <span>{t("landing.preview.sample")}</span>
            </figcaption>
            <div className="landing-product-grid">
              <ul className="landing-product-sidebar">
                <li><LayoutDashboard aria-hidden="true" />{t("dashboard.menu")}</li>
                <li className="landing-product-current"><ListTodo aria-hidden="true" />{t("task.menu")}</li>
                <li><ClipboardCheck aria-hidden="true" />{t("reports.title")}</li>
                <li><MessageSquare aria-hidden="true" />{t("community.menu")}</li>
              </ul>
              <div className="landing-product-body">
                <div className="landing-product-heading">
                  <p>{t("landing.preview.branch.east")}</p>
                  <strong>{t("landing.preview.inspection")}</strong>
                </div>
                <TranslationPreview stacked />
              </div>
            </div>
          </figure>
        </section>

        <section id="features" tabIndex={-1} className="landing-features" aria-labelledby="landing-features-title">
          <div className="landing-wrap">
            <p className="landing-eyebrow">{t("landing.nav.features")}</p>
            <div className="landing-feature-main">
              <div>
                <h2 id="landing-features-title">
                  {t("landing.features.translation.titleLead")}<wbr />
                  {t("landing.features.translation.titleEnd")}
                </h2>
                <p className="landing-intro">{t("landing.features.translation.description")}</p>
              </div>
              <figure className="landing-translation-figure">
                <figcaption className="landing-product-bar">
                  <span>{t("landing.preview.reportTranslation")}</span>
                  <span>{t("landing.preview.sample")}</span>
                </figcaption>
                <TranslationPreview example="reportExample" />
              </figure>
            </div>

            <div className="landing-feature-pair">
              <article className="landing-feature-detail">
                <h3>{t("landing.features.progress.title")}</h3>
                <p className="landing-intro">{t("landing.features.progress.description")}</p>
                <div className="landing-progress">
                  <table>
                    <caption>
                      <span className="landing-product-bar">
                        <span>{t("landing.preview.progress")}</span>
                        <span>{t("landing.preview.sample")}</span>
                      </span>
                    </caption>
                    <thead>
                      <tr>
                        <th scope="col">{t("landing.preview.task")}</th>
                        <th scope="col">{t("landing.preview.branch.label")}</th>
                        <th scope="col">{t("landing.preview.status")}</th>
                      </tr>
                    </thead>
                    <tbody>
                      {progressRows.map(([task, branch, state]) => (
                        <tr key={task}>
                          <th scope="row">{t(`landing.preview.${task}`)}</th>
                          <td>{t(`landing.preview.branch.${branch}`)}</td>
                          <td>{t(`reportFlow.assignmentStatus.${state}`)}</td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                </div>
              </article>

              <article className="landing-feature-detail">
                <h3>{t("landing.features.organization.title")}</h3>
                <p className="landing-intro">{t("landing.features.organization.description")}</p>
                <ol className="landing-organization" aria-label={t("landing.features.organization.structure")}>
                  {organizationLevels.map(({ key, Icon }) => (
                    <li key={key}>
                      <Icon aria-hidden="true" />
                      <strong>{t(`landing.features.organization.${key}.name`)}</strong>
                      <span>{t(`landing.features.organization.${key}.role`)}</span>
                    </li>
                  ))}
                </ol>
              </article>
            </div>
          </div>
        </section>

        <Workflow />

        <section className="landing-closing" aria-labelledby="landing-closing-title">
          <div className="landing-wrap landing-closing-inner">
            <h2 id="landing-closing-title">{t("landing.closing.title")}</h2>
            {canEnter && (
              <Link className="landing-button landing-button-light" to={primaryTo}>
                {primaryLabel}
                <ArrowRight aria-hidden="true" />
              </Link>
            )}
          </div>
        </section>
      </main>

      <footer className="landing-footer">
        <div className="landing-wrap landing-footer-inner">
          <Link to="/" aria-label={t("layout.home")} className="landing-brand"><BrandLogo /></Link>
          <nav aria-label={t("landing.nav.footer")}>
            <a href="#features">{t("landing.nav.features")}</a>
            <a href="#workflow">{t("landing.nav.workflow")}</a>
            {canEnter && !user && <Link to="/verify-email">{t("verifyEmail.title")}</Link>}
          </nav>
        </div>
      </footer>
    </div>
  )
}
