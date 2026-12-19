import { protectedApi } from "../../../api/protectedApi.js"
import { createDashboardApi } from "../lib/dashboardApiContract.js"

export const dashboardApi = createDashboardApi(protectedApi)
