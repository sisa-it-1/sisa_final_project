import { protectedApi } from "../../../api/protectedApi.js"
import { createNotificationApi } from "../lib/notificationApiContract.js"

export const notificationApi = createNotificationApi(protectedApi)
