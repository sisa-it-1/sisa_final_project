import { createBrowserRouter } from "react-router"
import { PublicLayout } from "@/components/layout/PublicLayout"
import HomePage from "@/pages/HomePage"
import SignupPage from "@/pages/SignupPage"
import NotFoundPage from "@/pages/NotFoundPage"

export const router = createBrowserRouter([
  {
    Component: PublicLayout,
    children: [
      { index: true, Component: HomePage },
      { path: "signup", Component: SignupPage },
      { path: "*", Component: NotFoundPage },
    ],
  },
])
