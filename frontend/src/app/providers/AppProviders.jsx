import { QueryClientProvider } from "@tanstack/react-query"
import { queryClient } from "@/app/providers/queryClient"
import { Toaster } from "@/components/ui/sonner"
import { AuthProvider } from "@/features/auth/context/AuthProvider"
import { authOwner } from "./authOwner"

export function AppProviders({ children }) {
  return (
    <QueryClientProvider client={queryClient}>
      <AuthProvider owner={authOwner}>{children}</AuthProvider>
      <Toaster />
    </QueryClientProvider>
  )
}
