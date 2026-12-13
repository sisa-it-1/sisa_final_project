import { ArrowLeft } from "lucide-react"
import { Link } from "react-router"
import { Button } from "@/components/ui/button"

export default function NotFoundPage() {
  return (
    <main lang="ja" className="grid min-h-svh place-items-center bg-zinc-50 px-4 py-10">
      <div className="max-w-md text-center">
        <p className="text-6xl font-bold tracking-tight sm:text-7xl">404</p>
        <h1 className="mt-5 text-xl font-semibold sm:text-2xl">
          ページが見つかりません
        </h1>
        <p className="mt-3 text-sm leading-6 text-muted-foreground">
          お探しのページは存在しないか、
          <br className="sm:hidden" />
          移動した可能性があります。
        </p>
        <Button asChild size="lg" className="mt-7 h-11">
          <Link to="/">
            <ArrowLeft aria-hidden="true" />
            ホームに戻る
          </Link>
        </Button>
      </div>
    </main>
  )
}
