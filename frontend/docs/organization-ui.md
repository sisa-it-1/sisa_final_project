# O09 組織管理画面と O10 統合確認

組織の8画面を開発環境で実APIに接続した。日本語・韓国語の表示と既存の共通フォームを使用する。

| 画面 | ルート | API |
| --- | --- | --- |
| 会社選択 | `/tenants/select` | `GET /api/tenants/me`、`POST /api/auth/tenant-context` |
| 招待受諾 | `/invite` | `POST /api/invitations/accept` |
| 会社登録・設定 | `/tenants/new`、`/organization/settings` | `POST /api/tenants`、`GET/PATCH /api/tenants/current` |
| 店舗一覧・詳細 | `/organization/branches`、`/organization/branches/:branchId` | `GET /api/branches`、`GET /api/branches/{branchId}` |
| 店舗登録・編集 | `/organization/branches/new`、`/organization/branches/:branchId/edit` | `POST /api/branches`、`PATCH /api/branches/{branchId}` |
| スタッフ一覧 | `/organization/members` | `GET /api/memberships` |
| 所属・権限編集 | `/organization/members/:membershipId/edit` | `PATCH /api/memberships/{membershipId}`、`PUT /api/memberships/{membershipId}/branches/{branchId}` |
| 招待管理 | `/organization/invitations` | `GET/POST /api/invitations`、`POST /api/invitations/{invitationId}/revoke` |

## 連携契約

- 会社選択・切替は認証の共通排他で実行する。会員情報の確認後、認証状態と会社別キャッシュを更新する。会社単位の画面は TENANT Scope で表示する。操作権限の最終判断はサーバーが行う。
- 店舗一覧は利用可能な ACTIVE 店舗を取得する。スタッフ一覧は会社管理者が会社全体を取得でき、店長は対象店舗を指定して権限の範囲内で取得する。所属編集画面の初期値は、取得を許可されたスタッフ一覧のページから探す。
- 招待一覧のステータスフィルターにはサーバーが受け付ける `PENDING`、`ACCEPTED`、`REVOKED` を使う。期限切れの PENDING 行は `expired` で区別する。招待一覧ではレスポンスにある項目を表示する。
- 招待リンクを開いた未ログイン会員は同じ画面でログインできる。受諾トークンはフラグメントから取得して URL から削除し、画面内のメモリに保持する。新規登録・メール認証を行った場合は、既存の招待リンクを開き直す。

## 確認記録

- 組織関連の Node テスト 71 件、ESLint、Vite Build が成功した。ビルド時に既存のバンドルサイズ警告が出る。
- Docker バックエンド `798f475` と独立 Vite `http://127.0.0.1:5174` で、既存のローカル会員のログインと所属会社が空の場合の表示を確認した。Flyway V3 は適用済み。
- 会社選択画面を再度開き、既に選択されていた会社のカードに選択済みと表示され、会社情報画面に同じ会社名と有効状態が表示されることを確認した。
- 新規の会社選択リクエストと以降の書き込み系 E2E は確認対象のテストデータで実施する。

## 最小の実機確認順序

1. 有効な会社所属を持つテスト会員でログインし、会社カードを選択する。カードに選択済みと表示されることを確認する。
2. 選択した会社の設定と店舗一覧を開き、現在の会社の情報が表示されることを確認する。会社を切り替えられる会員では、切替前の会社の情報が表示されないことも確認する。
3. 書き込みを検証する場合は、確認対象のテストデータで店舗の登録・更新、スタッフの所属・役割変更、招待の発行・受諾・取消を確認する。会社管理者と店長・スタッフの権限が異なるケースを確認する。
