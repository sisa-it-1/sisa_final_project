import { protectedApi } from "../../../api/protectedApi.js"

export const organizationApi = {
  getMyMemberships(signal) {
    return protectedApi.get("/organizations/me/memberships", { signal })
  },
}
