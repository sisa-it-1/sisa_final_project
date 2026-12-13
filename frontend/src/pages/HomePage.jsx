import { useState } from "react"
import { Activity, Link2, LoaderCircle, Server } from "lucide-react"
import { toast } from "sonner"
import api from "@/api/client"
import { Button } from "@/components/ui/button"
import { Card, CardContent, CardFooter, CardHeader } from "@/components/ui/card"
import { cn } from "@/lib/utils"

const states = {
  idle: { label: "未確認", color: "bg-zinc-400" },
  loading: { label: "確認中", color: "bg-amber-500" },
  success: { label: "正常応答", color: "bg-emerald-600" },
  failure: { label: "接続失敗", color: "bg-destructive" },
}

function HomePage() {
  const [status, setStatus] = useState("idle")
  const loading = status === "loading"
  const { label, color } = states[status]

  async function checkHealth() {
    if (loading) return
    setStatus("loading")

    try {
      const { data } = await api.get("/health")
      if (data?.status === "UP") {
        setStatus("success")
        toast.success("バックエンドに接続できました")
        return
      }
    } catch (error) {
      if (error.kind === "cancelled") {
        setStatus("idle")
        return
      }
    }

    setStatus("failure")
    toast.error("接続先とサーバーの状態を確認してください")
  }

  return (
    <main lang="ja" className="grid min-h-svh place-items-center bg-zinc-50 px-4 py-10">
      <div className="w-full max-w-md">
        <div className="mb-7 text-center">
          <h1 className="flex items-center justify-center gap-2.5 text-2xl font-bold tracking-tight">
            <span className="rounded-lg bg-primary p-2 text-primary-foreground">
              <Link2 aria-hidden="true" className="size-5 -rotate-45" />
            </span>
            Tsunagu-Work
          </h1>
          <p className="mt-3 text-sm text-muted-foreground">開発環境の動作確認</p>
        </div>

        <Card>
          <CardHeader>
            <h2 className="flex items-center gap-2 font-semibold sm:text-lg">
              <Server aria-hidden="true" className="size-5" />
              バックエンド接続確認
            </h2>
          </CardHeader>
          <CardContent>
            <div className="flex flex-wrap items-center justify-between gap-2 rounded-lg bg-muted px-4 py-4 text-sm">
              <span className="text-muted-foreground">API・DBの状態</span>
              <span role="status" className="flex items-center gap-2 font-medium">
                <span aria-hidden="true" className={cn("size-2 rounded-full", color)} />
                {label}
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
              接続を確認する
            </Button>
          </CardFooter>
        </Card>
      </div>
    </main>
  )
}

export default HomePage
