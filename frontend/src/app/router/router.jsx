import {
  Bell,
  Building2,
  ClipboardList,
  ClipboardCheck,
  LayoutDashboard,
  ListTodo,
  Mail,
  MessagesSquare,
  Settings,
  Store,
  UserRound,
  UsersRound,
} from "lucide-react"
import { createBrowserRouter } from "react-router"
import { AppLayout } from "@/components/layout/AppLayout"
import { PublicLayout } from "@/components/layout/PublicLayout"
import AccountPage from "@/pages/AccountPage"
import ReportPage from "@/pages/ReportPage"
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
import TenantSelectPage from "@/features/organization/pages/TenantSelectPage"
import { TenantRequired } from "@/features/organization/components/OrganizationPageControls"
import BranchListPage from "@/features/organization/pages/BranchListPage"
import BranchDetailPage from "@/features/organization/pages/BranchDetailPage"
import BranchCreatePage from "@/features/organization/pages/BranchCreatePage"
import BranchEditPage from "@/features/organization/pages/BranchEditPage"
import MembershipListPage from "@/features/organization/pages/MembershipListPage"
import MembershipEditPage from "@/features/organization/pages/MembershipEditPage"
import InvitationManagePage from "@/features/organization/pages/InvitationManagePage"
import { GuestRoute } from "./GuestRoute"
import { ProtectedRoute } from "./ProtectedRoute"
import TenantCreatePage from "@/features/organization/pages/TenantCreatePage"
import TenantSettingsPage from "@/features/organization/pages/TenantSettingsPage"
import InvitationAcceptPage from "@/features/organization/pages/InvitationAcceptPage"
import TaskListPage from "@/features/task/pages/TaskListPage"
import TaskCreatePage from "@/features/task/pages/TaskCreatePage"
import TaskDetailPage from "@/features/task/pages/TaskDetailPage"
import AssignmentListPage from "@/features/task/pages/AssignmentListPage"
import AssignmentDetailPage from "@/features/task/pages/AssignmentDetailPage"
import NotificationListPage from "@/features/notification/pages/NotificationListPage"
import DashboardPage from "@/features/dashboard/pages/DashboardPage"

// 詳細・編集・作成画面でも一覧メニューを現在地として示すため、子パスを持つメニューは end を付けない。
// /app は /app/reports と区別するため end を付ける。権限による絞り込みは AppLayout で行う
const navigation = [
  {
    to: "/app",
    labelKey: "account.title",
    icon: UserRound,
    end: true,
  },
  { to: "/dashboard", labelKey: "dashboard.menu", icon: LayoutDashboard },
  { to: "/app/reports", labelKey: "reports.title", icon: ClipboardList },
  { to: "/tasks", labelKey: "task.menu", icon: ListTodo },
  { to: "/assignments", labelKey: "task.assignmentMenu", icon: ClipboardCheck },
  { to: "/notifications", labelKey: "notification.menu", icon: Bell },
  {
    to: "/community",
    labelKey: "community.menu",
    icon: MessagesSquare,
  },
  {
    to: "/tenants/select",
    labelKey: "organization.tenants.title",
    icon: Building2,
    end: true,
  },
  {
    to: "/organization/branches",
    labelKey: "organization.branches.title",
    icon: Store,
  },
  {
    to: "/organization/members",
    labelKey: "organization.members.title",
    icon: UsersRound,
  },
  {
    to: "/organization/invitations",
    labelKey: "organization.invitations.title",
    icon: Mail,
    end: true,
  },
  {
    to: "/organization/settings",
    labelKey: "organization.tenants.settings.title",
    icon: Settings,
    end: true,
  },
]

export const router = createBrowserRouter([
  {
    Component: PublicLayout,
    children: [
      { index: true, Component: HomePage },
      { path: "invite", Component: InvitationAcceptPage },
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
          {
            // Match the selected authenticated company; never select a company through a task URL.
            Component: TenantRequired,
            children: [
              { path: "tasks", Component: TaskListPage },
              { path: "tasks/new", Component: TaskCreatePage },
              { path: "tasks/:taskId", Component: TaskDetailPage },
              { path: "assignments", Component: AssignmentListPage },
              { path: "assignments/:assignmentId", Component: AssignmentDetailPage },
            ],
          },
          {
            // 業務報告は選択中の会社に紐づく。会社未選択のときは画面も API も使わない
            Component: TenantRequired,
            children: [{ path: "app/reports", Component: ReportPage }],
          },
          {
            // 通知は選択中の会社に紐づく。会社未選択のときは画面も API も使わない
            Component: TenantRequired,
            children: [{ path: "notifications", Component: NotificationListPage }],
          },
          {
            // ダッシュボードは選択中の会社の集計だけを表示する。会社未選択のときは画面も API も使わない
            Component: TenantRequired,
            children: [{ path: "dashboard", Component: DashboardPage }],
          },
          {
            // 会社を選ぶ前は掲示板を表示せず、API も呼ばない。会社を切り替えると画面を作り直す
            Component: TenantRequired,
            children: [
              { path: "community", Component: BoardListPage },
              { path: "community/boards/:boardId", Component: PostListPage },
              { path: "community/boards/:boardId/posts/new", Component: PostCreatePage },
              { path: "community/posts/:postId", Component: PostDetailPage },
              { path: "community/posts/:postId/edit", Component: PostEditPage },
            ],
          },
          {
            path: "tenants/select",
            Component: TenantSelectPage,
          },
          {
            Component: TenantRequired,
            children: [
              {
                path: "organization/branches",
                Component: BranchListPage,
              },
              {
                path: "organization/branches/new",
                Component: BranchCreatePage,
              },
              {
                path: "organization/branches/:branchId",
                Component: BranchDetailPage,
              },
              {
                path: "organization/branches/:branchId/edit",
                Component: BranchEditPage,
              },
              {
                path: "organization/members",
                Component: MembershipListPage,
              },
              {
                path: "organization/members/:membershipId/edit",
                Component: MembershipEditPage,
              },
              {
                path: "organization/invitations",
                Component: InvitationManagePage,
              },
              {
                path: "organization/settings",
                Component: TenantSettingsPage,
              },
            ],
          },
          {
            path: "tenants/new",
            Component: TenantCreatePage,
          },
        ],
      },
    ],
  },
])