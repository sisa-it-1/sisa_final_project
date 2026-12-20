import { useState } from "react"
import { ArrowRight, Check, Paperclip } from "lucide-react"
import { useTranslation } from "react-i18next"

const steps = [
  { key: "publish", status: "landing.preview.published" },
  { key: "assign", status: "reportFlow.assignmentStatus.ASSIGNED" },
  { key: "report", status: "reportFlow.assignmentStatus.IN_REVIEW" },
  { key: "review", status: "reportFlow.assignmentStatus.APPROVED" },
]

const translationExamples = {
  instruction: { source: "ja", target: "ko" },
  reportExample: { source: "ko", target: "ja" },
}

export function TranslationPreview({ example = "instruction", stacked = false }) {
  const { t } = useTranslation()
  const { source, target } = translationExamples[example]

  return (
    <div className={stacked ? "landing-translation landing-translation-stacked" : "landing-translation"}>
      <div>
        <p className="landing-preview-label">{t(`landing.preview.original.${source}`)}</p>
        <p lang={source}>{t(`landing.preview.${example}`, { lng: source })}</p>
      </div>
      {!stacked && <ArrowRight aria-hidden="true" />}
      <div>
        <p className="landing-preview-label">{t(`landing.preview.translated.${target}`)}</p>
        <p lang={target}>{t(`landing.preview.${example}`, { lng: target })}</p>
      </div>
    </div>
  )
}

function WorkflowPreview({ step, status, active }) {
  const { t } = useTranslation()

  return (
    <figure className="landing-workflow-panel" aria-hidden={active ? undefined : true}>
      <figcaption className="landing-product-bar">
        <span>{t(`landing.workflow.${step}.screen`)}</span>
        <span>{t("landing.preview.sample")}</span>
      </figcaption>
      <div className="landing-workflow-body">
        <div className="landing-workflow-record">
          <p className="landing-workflow-task">{t("landing.preview.inspection")}</p>
          <span className="landing-workflow-status">
            {step === "review" && <Check aria-hidden="true" />}
            {t(status)}
          </span>
        </div>
        <dl className="landing-workflow-meta">
          <div>
            <dt className="landing-preview-label">{t("landing.preview.branch.label")}</dt>
            <dd>{t("landing.preview.branch.east")}</dd>
          </div>
          <div>
            <dt className="landing-preview-label">{t("reportFlow.assignment.dueAt")}</dt>
            <dd><time dateTime="2026-12-21T10:00:00">{t("landing.preview.dueDate")}</time></dd>
          </div>
          {step !== "publish" && (
            <div>
              <dt className="landing-preview-label">{t("landing.preview.assignee.label")}</dt>
              <dd>{t("landing.preview.assignee.name")}</dd>
            </div>
          )}
        </dl>
        {step === "assign" ? (
          <TranslationPreview stacked />
        ) : (
          <div className="landing-workflow-note">
            <p className="landing-preview-label">{t(`landing.workflow.${step}.field`)}</p>
            <p>{t(step === "publish" ? "landing.preview.publishNote" : "landing.preview.reportNote")}</p>
            {step !== "publish" && (
              <span className="landing-workflow-file">
                <Paperclip aria-hidden="true" />
                {t("landing.preview.photo")}
              </span>
            )}
          </div>
        )}
      </div>
    </figure>
  )
}

export function Workflow() {
  const { t } = useTranslation()
  const [current, setCurrent] = useState(0)

  return (
    <section id="workflow" tabIndex={-1} className="landing-wrap landing-workflow" aria-labelledby="landing-workflow-title">
      <p className="landing-eyebrow">{t("landing.nav.workflow")}</p>
      <h2 id="landing-workflow-title">{t("landing.workflow.title")}</h2>
      <div className="landing-workflow-grid">
        <ol className="landing-steps">
          {steps.map(({ key: step }, index) => (
            <li key={step}>
              <button
                type="button"
                aria-pressed={index === current}
                aria-controls="landing-workflow-preview"
                onClick={() => setCurrent(index)}
              >
                <span className="landing-step-number" aria-hidden="true">{String(index + 1).padStart(2, "0")}</span>
                <span>
                  <strong>{t(`landing.workflow.${step}.title`)}</strong>
                  <span className="landing-step-description">{t(`landing.workflow.${step}.description`)}</span>
                </span>
                <ArrowRight aria-hidden="true" />
              </button>
            </li>
          ))}
        </ol>

        <div id="landing-workflow-preview" className="landing-workflow-preview" aria-live="polite" aria-atomic="true">
          {steps.map(({ key, status }, index) => (
            <WorkflowPreview key={key} step={key} status={status} active={index === current} />
          ))}
        </div>
      </div>
    </section>
  )
}
