# Tsunagu-Work frontend development guidelines

## Project Overview

Tsunagu-Work is a B2B SaaS application for multilingual teams. Headquarters
assigns tasks to stores, employees submit reports, and reviewers approve work
and track progress. Support communication throughout this workflow on mobile
and desktop. Japanese is the default UI language. Also support Korean.

## Agent Responsibilities

- Work exclusively on the frontend while the maintainer develops the backend
  in a separate Git worktree.
- Check the working directory, branch, Git status, and applicable instructions
  before editing. Preserve existing user changes and the project structure.
- Confirm API contracts against the actual implementation. Work only within
  the user-approved scope and report results in Korean.

## File Modification Boundaries

- For routine frontend tasks, edit only the assigned files under `frontend/**`.
  Treat everything outside it as read-only. If a backend change is needed,
  report the required change and why. Leave implementation to the maintainer.
- These instructions guide agent behavior. They do not enforce filesystem
  access controls. Never read or print `.env` contents or actual secret keys.

## Technology Stack

- The existing project uses JavaScript ES modules, JSX, React, Vite, npm,
  Axios, and ESLint. Check `package.json` for declared dependencies and scripts,
  `package-lock.json` for resolved versions, and the root `.nvmrc` and frontend
  `Dockerfile` for Node.js. Both currently specify Node.js 26.15.0.
- FE-01 uses Tailwind CSS, shadcn/ui components, Radix UI, Lucide React,
  Sonner, React Router, TanStack Query, React Hook Form, Zod, i18next, and
  react-i18next. Reuse the shared components and form patterns in [README.md](README.md).
- Consider Recharts and date-fns only when later features need them. Vitest
  and React Testing Library are planned for future automated tests.
- Use JavaScript and JSX exclusively. Do not introduce TypeScript or TSX.
  When configuring shadcn/ui, keep `"tsx": false` in `components.json`.

## Architecture

Use `src/features/health/` as the working example of feature-based architecture.
The target layout below also includes future features.
Create files and directories only as needed. Avoid empty directories and
unused boilerplate. Extend the existing React project in place.

```text
frontend/
  AGENTS.md
  README.md
  src/
    app/
      providers/
      router/
    api/
    components/
      ui/
      common/
      layout/
    features/
      auth/
      company/
      task/
      report/
      community/
      dashboard/
    pages/
    hooks/
    lib/
    i18n/
      locales/
        ja/
        ko/
    assets/
    main.jsx
    index.css
```

Keep feature-specific components, hooks, and logic together. Compose pages
from features. Reserve top-level hooks, utilities, and components for shared
behavior. Keep application providers and routing under `src/app/`.

## React Coding Guidelines

- Use functional components and ES modules. Name components in PascalCase
  and variables and functions in camelCase.
- Separate rendering, business logic, and API communication. Extract custom
  hooks when they clarify behavior or remove duplication. Prefer composition
  and keep components easy to understand and maintain.
- Follow `eslint.config.js` and the root `.editorconfig`. Use UTF-8, LF, a final
  newline, and two spaces for JS, JSX, JSON, CSS, and HTML.
- Use semantic, accessible HTML. Account for loading, error, and empty states
  in both mobile and desktop layouts.

## State Management

- Use TanStack Query for server state and local React state for local UI
  interactions. Use Context only for values shared across a component tree.
  Avoid unnecessary global state. Require approval for Redux or Zustand.
- Never automatically retry failed mutations. Prevent authentication retry
  loops. On identity changes, cancel pending user-specific requests and
  remove stale cached data before showing another user's information.

## API Integration

- Reuse the default Axios client in `src/api/client.js`. Its base URL is
  `/api` and its timeout is 10000 ms. Use `api.get("/auth/me")` for
  `GET /api/auth/me`. Never repeat the `/api` prefix in client calls.
- Before implementing a request, compare `docs/auth/` with the relevant
  controller, request and response DTOs, security configuration, `ErrorCode`
  definitions, and integration tests. Report discrepancies before relying
  on disputed behavior. Never invent endpoints or response fields.
- Handle HTTP status and Spring `ProblemDetail` responses. Use the backend
  `code` for localized messages and `errors` for validation details when
  present. Provide a safe fallback for unknown codes and network failures.
- Clearly identify mocks and keep them separate from live API data.

## Authentication and Security

Before changing authentication, compare the [API design](../docs/auth/api-design.md)
with the current backend on `main`. Check the DTOs, `SecurityConfig`,
`PublicApiEndpoints`, `CsrfController`, `AuthController`, error codes and integration
tests. Distinguish the source revision from the running image.

### Implemented authentication flow

1. Reuse [AuthProvider](src/features/auth/context/AuthProvider.jsx) and
   [useAuth](src/features/auth/hooks/useAuth.js). Keep the provider inside
   QueryClientProvider and outside RouterProvider. Use the shared credentials
   schema. Lock submissions before asynchronous validation and reject overlaps.
2. Reuse [authApi](src/features/auth/api/authApi.js). Each authentication POST,
   including public requests, uses [withCsrfToken](src/features/auth/lib/csrfToken.js).
   It gets `/api/auth/csrf` and sends the JSON `token` under the returned
   `headerName` (`X-XSRF-TOKEN`). Let the browser handle the cookie. Never copy
   its value. Never retry authentication POSTs automatically, even on 403.
3. Keep the candidate from `POST /api/auth/login` local to the attempt.
   Validate it with `getMe(candidate, signal)`. The shared client currently
   permits Bearer only for `GET /api/auth/me`. Require ACTIVE responses,
   matching user IDs and normalized emails matching the submitted email.
   Use the verified profile from Me, including its latest display name.
4. Cancel obsolete requests on navigation and unmount. Check request identity,
   cancellation and expiry after asynchronous work, including cache cleanup.
   Only then call `setAccessToken` and commit authenticated state. GuestRoute
   redirects to `/app`. ProtectedRoute must hide unconfirmed or expired sessions.
5. Keep expiry checks on render, focus, page restoration and visibility changes
   as well as the timer. A reload or expiry requires another login.

On identity changes, cancel pending queries and clear stale data before showing
the next account. The provider currently clears the entire QueryClient cache.
Scope future user-specific query keys by user and tenant as appropriate.
Forward each query function's AbortSignal to the HTTP client. Clearing a
mutation cache does not cancel work already running on the server.

### Credentials and permissions

- Keep credentials in memory only. Never expose tokens through AuthContext.
  Never persist passwords or verification codes. Keep credentials out of
  router state, history, query keys, mutation caches, logs and test artifacts.
- Never put access tokens in localStorage, sessionStorage, or any persistent
  browser storage. Use the Bearer header only for requests that require it.
  Never send credentials to unrelated external origins.
- The backend sets the refresh token in an HttpOnly cookie. Never try to
  read the raw token in JavaScript or persist a copy in browser storage.
- Verify refresh and logout endpoints against current controllers and tests
  on `main`. Never invent either API. Internal rotation support alone does
  not establish a public HTTP contract.
- Route guards improve user experience. The backend must enforce authorization
  on every protected operation. Authentication alone grants no company,
  store, or business-level permissions.
- Never expose tokens in URLs or logs. Do not log passwords, sensitive
  personal data, or complete authentication responses. Never put server-side
  secrets in `VITE_` variables.

## Internationalization

Use i18next and react-i18next with Japanese (`ja`) as the default and Korean
(`ko`) as the additional language. Use translation keys for user-facing text,
including accessible labels and friendly messages mapped from backend error
codes. Keep UI localization separate from community content translation.

## UI and Accessibility

Design for frequent business tasks. Use consistent typography and spacing,
clear visual hierarchy, and reusable common components. Associate labels
with form controls, support keyboard navigation, and keep focus visible.
Make workflows responsive and usable on mobile. Show actionable errors,
loading feedback, and meaningful empty states. Avoid unnecessary animation
and decoration.

- Reuse the blue and zinc light theme, semantic CSS variables in `src/index.css`,
  and existing shadcn/ui components. Avoid repeated hex values in features.
  Pair status colors with text or icons. Check Japanese and Korean wrapping,
  keyboard focus, and touch targets on narrow screens.
- Use PublicLayout and AppLayout as separate layout routes. Keep one main
  landmark and preserve the skip link. Compose AuthLayout inside a public
  page. Use PageHeader on application pages. Both supply the page heading.
- Pass one navigation array to AppLayout for the desktop sidebar and mobile
  drawer. Use unique paths to implemented routes only. Hidden links never
  replace backend authorization.
- Keep the media query in MobileNavigation synchronized with Tailwind's
  `lg` breakpoint (64rem). Preserve Radix Dialog naming, focus trapping,
  Escape handling, focus restoration, and background scroll locking.
  Verify cleanup on route changes and when switching to desktop.

## Parallel Development

- Leave the backend worktree untouched. Obtain approval before creating any
  additional worktree. Do not modify backend or Nginx configuration without
  explicit approval for a scope change.
- Do not start a second full Docker Compose environment. Both worktrees share
  the Compose project name `sisa_final_project`. Avoid port, network, volume,
  and container conflicts.
- Prefer an independent Vite development server on an available port with a
  same-origin proxy. Vite forwards `/api/` to the existing Nginx at
  `http://127.0.0.1:28080` by default. Set `DEV_API_PROXY_TARGET` only for a
  different trusted Nginx address. Preserve the Nginx mapping from
  `/api/health` to `/actuator/health`.

## Git Workflow

Follow GitHub Flow in this order.

Issue → Feature Branch → Small implementation → Verification → Human review
→ Commit → Push → Pull Request → CI → Merge

Use `feature/{issue-number}-{feature-name}` for branches. Recommend Conventional
Commits with Japanese descriptions, for example
`docs(frontend): 開発規約を追加 (#66)`.

The human maintainer performs Git writes. Never independently run `git add`,
`git commit`, `git push`, `git merge`, `git rebase`, `git reset`, `git stash`,
`git checkout`, or `git switch`. Do not create or delete branches or perform
destructive Git operations. Implement only the current commit scope, verify
it, report results, and stop.

## Verification

Run mutations in a shared environment only with explicit approval for the
current task and only for the authorized test accounts. Before sending mail,
verify that SMTP targets local Mailpit with no external forwarding. Search
only for the test recipient. Report live API results separately from stubs.
Do not delete test records or messages without explicit approval.

For implementation tasks, preserve the frontend CI checks and run them from
`frontend/` in order.

```sh
npm ci
npm audit --audit-level=high
npm run lint
npm run build
```

When applicable, verify browser behavior, backend API integration, responsive
layouts, loading, error and empty states, form validation, accessibility,
and Docker and Nginx compatibility. Automated frontend test libraries are
optional during the MVP foundation phase. Maintain quality and security
standards throughout.

Documentation-only tasks need no unrelated dependency installation or runtime
checks. Inspect new files directly because ordinary Git diffs omit untracked
files. Never report an unexecuted check as successful. Mark it `Not Run` and
give the reason.

## Prohibited Actions

- Do not introduce TypeScript, TSX, Next.js, or unnecessary frameworks.
  Never delete or recreate the existing React project.
- Do not change Node.js versions without approval, upgrade dependencies
  unnecessarily, delete `package-lock.json`, or run `npm audit fix --force`.
- Do not disable ESLint rules to bypass errors, invent backend APIs, modify
  backend source code, expose secrets, or present mock data as real API data.
- Do not implement unrelated future commits or commit or push without
  approval. Leave Git writes to the maintainer.

## Reporting Format

Report every task in Korean using the following fields. Write the recommended
commit description in Japanese.

1. Work summary
2. New files
3. Modified files
4. Installed libraries and versions
5. Verification commands executed
6. Verification results
7. Checks not run and reasons
8. Known issues
9. Unimplemented features
10. Required backend changes
11. Changes outside `frontend/`
12. Recommended commit message
