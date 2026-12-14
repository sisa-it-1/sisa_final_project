import { QueryClientProvider } from "@tanstack/react-query"
import { queryClient } from "@/app/providers/queryClient"
import { Toaster } from "@/components/ui/sonner"

export function AppProviders({ children }) {
  return (
    <QueryClientProvider client={queryClient}>
      {children}
      <Toaster />
    </QueryClientProvider>
  )
}
