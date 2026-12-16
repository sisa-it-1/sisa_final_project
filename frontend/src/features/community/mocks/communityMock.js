// ※ 仮データ（MOCK）です。実際の API ではありません。
// 形はバックエンドの BoardResponse（#107）に合わせている。
// Controller ができたら api/communityApi.js に置き換える。
import { ApiError } from "@/api/errors"

const boards = [
  { id: "1", scope: "TENANT", branchId: null, name: "全社掲示板" },
  { id: "2", scope: "BRANCH", branchId: "7", name: "新宿店" },
  { id: "3", scope: "BRANCH", branchId: "8", name: "渋谷店" },
]

// 画面の状態を確かめるため、URL に ?mock=empty または ?mock=error を付けると切り替わる
function wait(mode) {
  return new Promise((resolve, reject) => {
    setTimeout(() => {
      if (mode === "error") reject(new ApiError("network"))
      else resolve()
    }, 300)
  })
}

export async function fetchMockBoards(mode) {
  await wait(mode)
  return mode === "empty" ? [] : boards
}