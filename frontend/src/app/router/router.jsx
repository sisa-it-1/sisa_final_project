import { MessagesSquare, UserRound } from "lucide-react"
import { createBrowserRouter } from "react-router"
import { AppLayout } from "@/components/layout/AppLayout"
import { PublicLayout } from "@/components/layout/PublicLayout"
import AccountPage from "@/pages/AccountPage"
import BoardListPage from "@/pages/community/BoardListPage"
import PostCreatePage from "@/pages/community/PostCreatePage"
import PostDetailPage from "@/pages/community/PostDetailPage"
import PostEditPage from "@/pages/community/PostEditPage"
import PostListPage from "@/pages/community/PostListPage"
import HomePage from "@/pages/HomePage"
import LoginPage from "@/pages/LoginPage"
import SignupPage from "@/pages/SignupPage"
import VerifyEmailPage from "@/pages/VerifyEmailPage"
import NotFoundPage from "@/pages/NotFoundPage"
import { GuestRoute } from "./GuestRoute"
import { ProtectedRoute } from "./ProtectedRoute"

const navigation = [
  { to: "/app", labelKey: "account.title", icon: UserRound, end: true },
  { to: "/community", labelKey: "community.menu", icon: MessagesSquare },
]

export const router = createBrowserRouter([
  {
    Component: PublicLayout,
    children: [
      { index: true, Component: HomePage },
      {
        Component: GuestRoute,
        children: [
          { path: "login", Component: LoginPage },
          { path: "signup", Component: SignupPage },
          { path: "verify-email", Component: VerifyEmailPage },
        ],
      },
      { path: "*", Component: NotFoundPage },
    ],
  },
  {
    Component: ProtectedRoute,
    children: [
      {
        element: <AppLayout navigation={navigation} homeTo="/app" />,
        children: [
          { path: "app", Component: AccountPage },
          { path: "community", Component: BoardListPage },
          { path: "community/boards/:boardId", Component: PostListPage },
          { path: "community/boards/:boardId/posts/new", Component: PostCreatePage },
          { path: "community/posts/:postId", Component: PostDetailPage },
          { path: "community/posts/:postId/edit", Component: PostEditPage },
        ],
      },
    ],
  },
])
