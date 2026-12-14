import { createBrowserRouter } from "react-router"
import { PublicLayout } from "@/components/layout/PublicLayout"
import HomePage from "@/pages/HomePage"
import SignupPage from "@/pages/SignupPage"
import VerifyEmailPage from "@/pages/VerifyEmailPage"
import NotFoundPage from "@/pages/NotFoundPage"

export const router = createBrowserRouter([
  {
    Component: PublicLayout,
    children: [
      { index: true, Component: HomePage },
      { path: "signup", Component: SignupPage },
      { path: "verify-email", Component: VerifyEmailPage },
      { path: "*", Component: NotFoundPage },
    ],
  },
])
