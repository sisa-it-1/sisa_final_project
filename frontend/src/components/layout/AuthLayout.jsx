import { Card, CardContent, CardFooter, CardHeader } from "@/components/ui/card"

export function AuthLayout({ title, description, children, actions }) {
  return (
    <Card className="w-full max-w-md wrap-anywhere max-sm:gap-4 max-sm:py-4">
      <CardHeader className="max-sm:px-4">
        <h1 className="text-2xl font-bold tracking-tight text-balance">{title}</h1>
        {description && <p className="text-sm leading-6 text-muted-foreground">{description}</p>}
      </CardHeader>
      <CardContent className="max-sm:px-4">{children}</CardContent>
      {actions && (
        <CardFooter className="flex-wrap justify-center gap-2 max-sm:px-4">
          {actions}
        </CardFooter>
      )}
    </Card>
  )
}
