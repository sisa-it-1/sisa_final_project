import { useState } from "react"
import { useTranslation } from "react-i18next"
import { Activity, Link2, LoaderCircle, Server } from "lucide-react"
import { toast } from "sonner"
import api from "@/api/client"
import { LanguageSwitcher } from "@/components/common/LanguageSwitcher"
import { Button } from "@/components/ui/button"
import { Card, CardContent, CardFooter, CardHeader } from "@/components/ui/card"
import { cn } from "@/lib/utils"

const states = {
  idle: { labelKey: "health.idle", color: "bg-zinc-400" },
  loading: { labelKey: "health.loading", color: "bg-amber-500" },
  success: { labelKey: "health.success", color: "bg-emerald-600" },
  failure: { labelKey: "health.failure", color: "bg-destructive" },
}

function HomePage() {
  const { t, i18n } = useTranslation()
  const [status, setStatus] = useState("idle")
  const loading = status === "loading"
  const { labelKey, color } = states[status]

  async function checkHealth() {
    if (loading) return
    setStatus("loading")

    try {
      const { data } = await api.get("/health")
      if (data?.status === "UP") {
        setStatus("success")
        toast.success(i18n.t("health.connected"))
        return
      }
    } catch (error) {
      if (error.kind === "cancelled") {
        setStatus("idle")
        return
      }
    }

    setStatus("failure")
    toast.error(i18n.t("health.connectionFailed"))
  }

  return (
    <main className="relative grid min-h-svh place-items-center bg-zinc-50 px-4 py-20">
      <LanguageSwitcher />
      <div className="w-full max-w-md">
        <div className="mb-7 text-center">
          <h1 className="flex items-center justify-center gap-2.5 text-2xl font-bold tracking-tight">
            <span className="rounded-lg bg-primary p-2 text-primary-foreground">
              <Link2 aria-hidden="true" className="size-5 -rotate-45" />
            </span>
            Tsunagu-Work
          </h1>
          <p className="mt-3 text-sm text-muted-foreground">{t("health.description")}</p>
        </div>

        <Card>
          <CardHeader>
            <h2 className="flex items-center gap-2 font-semibold sm:text-lg">
              <Server aria-hidden="true" className="size-5" />
              {t("health.title")}
            </h2>
          </CardHeader>
          <CardContent>
            <div className="flex flex-wrap items-center justify-between gap-2 rounded-lg bg-muted px-4 py-4 text-sm">
              <span className="text-muted-foreground">{t("health.status")}</span>
              <span role="status" className="flex items-center gap-2 font-medium">
                <span aria-hidden="true" className={cn("size-2 rounded-full", color)} />
                {t(labelKey)}
              </span>
            </div>
          </CardContent>
          <CardFooter>
            <Button type="button" className="h-11 w-full" onClick={checkHealth} disabled={loading}>
              {loading ? (
                <LoaderCircle aria-hidden="true" className="motion-safe:animate-spin" />
              ) : (
                <Activity aria-hidden="true" />
              )}
              {t("health.check")}
            </Button>
          </CardFooter>
        </Card>
      </div>
    </main>
  )
}

export default HomePage
