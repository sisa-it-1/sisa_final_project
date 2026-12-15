import { QueryClientProvider } from "@tanstack/react-query"
import { queryClient } from "@/app/providers/queryClient"
import { Toaster } from "@/components/ui/sonner"
import { AuthProvider } from "@/features/auth/context/AuthProvider"

export function AppProviders({ children }) {
  return (
    <QueryClientProvider client={queryClient}>
      <AuthProvider>{children}</AuthProvider>
      <Toaster />
    </QueryClientProvider>
  )
}
