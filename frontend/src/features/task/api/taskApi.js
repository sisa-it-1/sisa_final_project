import { protectedApi } from "../../../api/protectedApi.js"
import { createTaskApi } from "../lib/taskApiContract.js"

export const taskApi = createTaskApi(protectedApi)
