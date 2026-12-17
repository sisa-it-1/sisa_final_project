import { createAuthOwner } from "../../features/auth/lib/authOwner.js"
import { queryClient } from "./queryClient.js"

// The application owns transport lifetime. React only subscribes to snapshots.
export const authOwner = createAuthOwner(queryClient, { origin: import.meta.env.AUTH_ORIGIN })
authOwner.initialize(import.meta.hot?.data.settled)

if (import.meta.hot) {
  import.meta.hot.dispose(data => {
    data.settled = authOwner.dispose()
  })
}
