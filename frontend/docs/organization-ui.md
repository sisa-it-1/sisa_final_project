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

## O10 検証結果

フロントエンドは #143 の `58c2cd8` にレビュー修正を適用して確認した。実HTTPとブラウザーではバックエンド `798f475`、REST DocsとBackendの回帰テストは最新 `main` の `a02499a` を使用した。既存のローカル MySQL・Redis のサービスとボリュームを維持した。

| 確認項目 | 結果 |
| --- | --- |
| Flyway・DB整合性 | 隔離MySQLの履歴で V1・V2・V3 の適用成功を確認。組織テストには複合FK、UNIQUE、時刻CHECK、Auditingの検証を含む |
| Backend | 組織265件（REST Docsと組織イベントを含む）、会社コンテキスト認証86件が成功。Spotless Check成功 |
| Frontend | Nodeテスト553件、ESLint、Vite Buildが成功。既存のバンドルサイズ警告あり |
| GitHub CI | [#143のBackend CIとFrontend CI](https://github.com/sisa-it-1/sisa_final_project/pull/143/checks) が `00e34f1` で成功。レビュー修正はローカルで検証済み |
| 実HTTP | 隔離したMySQL・Redis・Mailpitを使用し、組織API 15種類の正常応答を確認。401・403・404・409とCSRF拒否も確認 |
| 実ブラウザー | 隔離環境で管理者・スタッフ・店長の会員登録とMailpit認証、会社の作成・選択、店舗の登録・編集、招待の発行・受諾・取消、スタッフの店舗アクセス、店長による店舗所属解除と管理者による会社所属解除を確認 |
| API資料 | Spring REST Docsで組織API 15種類、90ファイルを生成。リクエスト・レスポンスの例ではJWT・CSRF・Cookie・招待トークンを伏せた |

### #143 レビュー対応

- スタッフ一覧の編集リンクで選択した店舗IDを維持する。店長が担当店舗を選択してスタッフの編集画面を開き、店舗所属を無効化できることを実ブラウザーで確認した。
- Refreshの応答で会社コンテキストが変わる場合は認証の世代を進める。旧コンテキストで発行済みのGETの結果を破棄し、待機中の更新を新トークンで送信しないことをテストで確認した。会社選択完了時の一覧再取得もテストし、実ブラウザーで再読み込みなしに「選択完了」へ切り替わることを確認した。
- スタッフの会社所属を解除した後、再ログインしても会社一覧に表示されず、以前の店舗詳細URLでは会社選択の案内が出ることを確認した。会社Aから会社Bへの切替と、A解除後もBの所属が維持されることは実HTTPで確認した。

### 実HTTPで確認した組織操作

| API | 成功時 | 画面・権限の確認事項 |
| --- | --- | --- |
| `GET /api/tenants/me` | 200 | 有効な所属のみ。A解除後もBを取得 |
| `POST /api/tenants` | 201 | ACCOUNTかつ作成資格のある会員。作成後に別途会社を選択 |
| `GET /api/tenants/current` | 200 | トークンで選択した会社のみ |
| `PATCH /api/tenants/current` | 200 | HQ_ADMINが更新。他社名に影響なし |
| `GET /api/branches` | 200 | 選択会社の有効店舗をページ取得 |
| `POST /api/branches` | 201 | HQ_ADMIN。重複名は409 `ORG_BRANCH_CONFLICT` |
| `GET /api/branches/{branchId}` | 200 | 別会社のIDは404 `ORG_NOT_FOUND` |
| `PATCH /api/branches/{branchId}` | 200 | 住所省略で維持、明示nullで削除。STAFFは403 `ORG_FORBIDDEN` |
| `GET /api/memberships` | 200 | 店長は管理する店舗を指定。別会社の店舗は404 |
| `PATCH /api/memberships/{membershipId}` | 204 | HQ_ADMINによる会社所属変更。A解除後もB所属を維持 |
| `PUT /api/memberships/{membershipId}/branches/{branchId}` | 204 | 店舗所属と役割の更新後に権限を再評価 |
| `POST /api/invitations` | 201 | 有効な招待の重複は409 `ORG_INVITATION_CONFLICT` |
| `GET /api/invitations` | 200 | 店舗・ステータスで絞り込み。トークン原文・ハッシュを返さない |
| `POST /api/invitations/{invitationId}/revoke` | 200 | PENDINGからREVOKEDへ更新 |
| `POST /api/invitations/accept` | 200 | 確認済み会員が受諾。JWT再発行なし。同じ招待の再受諾は400 |

会社選択・切替は `POST /api/auth/tenant-context` で別途確認した。ログイン時はACCOUNT、会社選択後はTENANTを受け取り、会社をまたいだ店舗参照は拒否される。A社の所属を解除するとA社への店舗アクセスは403 `ORG_MEMBERSHIP_REQUIRED` になり、B社への切替とB社内の店舗アクセスは成功する。

### 再実行

```sh
# ルートディレクトリから実行。O10専用の環境で使用するバックエンドのタグを指定する。
export O10_BACKEND_IMAGE=sisa_final_project-backend:main-798f475
export O10_RATE_KEY="$(openssl rand -base64 32)"
export O10_EMAIL_KEY="$(openssl rand -base64 32)"
export O10_JWT_KEY="$(openssl rand -base64 32)"
project="sisa-o10-$(date +%s)"
file=frontend/test/manual/organization-http-compose.yaml
trap 'docker compose -p "$project" -f "$file" down' EXIT
docker compose -p "$project" -f "$file" up -d --wait
backend_addr="$(docker compose -p "$project" -f "$file" port backend 8080)"
mail_addr="$(docker compose -p "$project" -f "$file" port mailpit 8025)"
node frontend/test/manual/organization-http-smoke.mjs "$backend_addr" "$mail_addr"
```

Composeはテスト専用ネットワークと一時ストレージを使用する。メールはテスト環境のMailpitで受信する。Backendテストは `main` の `backend` で `./gradlew spotlessCheck test --tests 'com.sisa.domain.organization.*' --tests 'com.sisa.domain.auth.*.TenantContext*IntegrationTest'` を実行する。

REST Docsは `codex/o10-organization-restdocs` の `backend` で `./gradlew test --tests '*OrganizationRestDocumentationTest'` を実行すると、`build/generated-snippets/organization/` に生成される。

### チームへの引き継ぎ

- [MembershipAccessの公開契約と権限マトリクス](../../docs/organization/membership-access.md) を他ドメインの連携基準とする。認証側は会社コンテキストを渡し、組織側はDB上の所属と役割を再検証する。
- V2 の `tenants.id`、`branches.(tenant_id,id)`、`tenant_memberships.(tenant_id,id)` を、後続の業務・報告・コミュニティ機能の参照に使用する。既存のV2を変更する場合は適用済み環境への影響を確認する。
- [#143](https://github.com/sisa-it-1/sisa_final_project/pull/143) はDraft。レビューとマージ後に統合ブランチを更新する。
- [#142](https://github.com/sisa-it-1/sisa_final_project/pull/142) の組織イベント発行は `main` にマージ済み。コミュニティ側の同期リスナーを接続した後、実際の掲示板保存と、保存失敗時の全体ロールバックを確認する。
