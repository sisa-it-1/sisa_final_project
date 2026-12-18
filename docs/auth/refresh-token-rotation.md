# Refresh Token Rotation・Reuse Detection設計・実装ガイド

> **現在のランタイムはIssue #116のv3である。** 以下の「現在のv3契約」が現行仕様であり、第1〜12章およびIssue #100の節はv2当時の実装・連携・計測履歴として保持する。旧メソッド・Key・Lua Scriptは現行ランタイムの契約ではない。

## 現在のv3契約（Issue #116）

`RefreshTokenService` は `RefreshTokenV3Repository` のみを利用する。v1/v2 Repositoryとテストは履歴として保持する。

| Key | 正規Record（区切り文字 `\|`） |
| --- | --- |
| `auth:refresh-token:v3:{tokenHash}` | `familyId / state / issuedAt / expiresAt` |
| `auth:refresh-family:v3:{familyId}` | `userId / familyId / status / currentTokenHash / createdAt / expiresAt / scope / tenantId` |

TokenはSecureRandom 32 bytesのBase64 URL-safe・Paddingなし43文字。SHA-256 HashをKeyに利用し、原文はRedis・MySQLに保存しない。Token状態はACTIVE / USED、Family状態はACTIVE / REVOKED。時刻は正規epoch milliseconds。ACCOUNTのtenantIdは `-`、TENANTは正のLongの正規文字列である。

主な型は `RefreshTokenV3Repository`、`RefreshTokenV3Codec`、`RefreshTokenV3FamilyMetadata`、`VerifiedRefreshTokenV3`、`RefreshTokenV3RotationResult`、`RotatedRefreshToken`。v3の検証・Rotation結果は認証コンテキストを保持する。公開JWTのsidはFamily IDと一致する。

- Local・Googleログインごとに独立ACCOUNT Familyを発行する。Familyのデフォルト絶対TTLは7日。Rotation時に期限と認証コンテキストを維持する。
- Luaで旧TokenをUSED、新TokenをACTIVEとし、currentTokenHashを更新する。KEEPTTL・PXAT、TTLおよびPEXPIRETIMEの検証を維持する。Luaの原子性は全障害時のRollbackを保証しない。
- Strict Rotation、Grace Periodなし。USED TokenをRotationに再利用すると対象Familyを失効し、別Familyには影響しない。Redisデータ不整合・障害はFail Closed。通信障害や結果不明のRotationを無条件に再試行しない。
- TENANT RefreshはRotation後に会員と会社所属を再検証する。無効な所属は401とし、新Tokenで対象Familyの失効を試みる。詳細は [Refresh API](refresh-api.md)。
- LogoutはACCOUNT / TENANTのACTIVE / USED Tokenで対象Familyを失効できる。所属再検証は不要。Access Tokenの即時失効は行わない。詳細は [Logout API](logout-api.md)。
- v1/v2セッションは継続利用できない。再ログインが必要。旧Keyは既存TTLで自然失効し、全Redis初期化・一括削除・新旧Backend混在運用は行わない。v2 Refreshは401、v2 Logoutはv3に存在しないTokenとして204とCookie削除を返し、v2 Keyを変更しない。

会社選択・切替・解除に伴う認証コンテキストの原子的更新はIssue #134で実装済み。`change-tenant-context-v3.lua` は検証済みJWT sid・userIdとCookieを照合し、同一FamilyのUSED再利用検出をContext比較より先に行う。ACTIVE TokenのContext不一致は変更せず409。旧TokenをUSED、新TokenをACTIVE、Familyのscope・tenantId・currentTokenHashを原子的に更新し、絶対期限を維持する。詳細：[会社コンテキストAPI設計・Frontend連携ガイド](tenant-context-api.md)。

---

**ここから下はv2の歴史的記録であり、現行v3契約ではない。**

- プロジェクト: Tsunagu-Work
- 関連Issue: [#67](https://github.com/sisa-it-1/sisa_final_project/issues/67)
- 前提: #56、#60、#62、#64
- 計測日: 2026-12-14（ローカルGradle XML / JaCoCo XML）
- 計測対象Commit: `ad20ff5baaec7126e369c8efd82aee1b3d121abb`
- 状態: Issue #67内部基盤の実装・ローカル検証記録。PR CIとは区別する。公開更新APIの最新仕様は [Issue #85](refresh-api.md) を参照する。

## 1. 目的・対象範囲

LocalログインのRefresh Token管理をv1からv2へ切り替え、Token Family単位の原子的Rotation、Reuse Detection、失効を提供する。Token原文はRedis・MySQLに保存しない。既存ログインAPIのレスポンス・Cookie属性・CSRF・Rate Limiting・JWT認証・MySQLスキーマを変更しない。

Issue #67の対象外であった公開更新APIはIssue #85で実装済み。ログアウトAPIはIssue #92で実装済み。全端末失効、Access Token Blacklist、Redis Cluster対応、Frontend連携、AWSデプロイは本Issueの対象外である。Googleログインは#100で既存Rotation基盤と統合済み。会員状態はRefreshServiceが再確認し、業務認可は後続課題とする。

## 2. TokenとFamilyのポリシー

| 項目 | 内容 |
| --- | --- |
| Token生成 | SecureRandom 32バイト、Base64 URL-safe・Paddingなし43文字 |
| Hash | SHA-256（US-ASCII）、小文字16進数64文字 |
| Family ID | UUID.randomUUID()、ログインごとに独立 |
| Family TTL | `app.auth.refresh-token.ttl`、デフォルト7日、1秒〜7日の整数秒 |
| 時刻 | UTC `jwtClock`、発行・Rotationの記録はミリ秒精度 |
| 有効条件 | `issuedAt <= now < expiresAt`、Familyも有効期間内 |
| Rotation | 元のFamilyの絶対有効期限を維持。延長なし |
| 再利用猶予 | なし（Strict Rotation） |
| 再試行 | 確定した衝突のみ最大3回の試行、通信障害や不明な結果では再試行しない |

## 3. Redisデータ設計

両KeyはRedis String。区切り文字 `|` を用いる正規の区切り形式で保存する（JSONではない）。時刻はUnix epoch millisecondsの正規10進表現とする。

| Key | Valueのフィールド順 |
| --- | --- |
| `auth:refresh-token:v2:{tokenHash}` | `familyId / state / issuedAt / expiresAt` |
| `auth:refresh-family:v2:{familyId}` | `userId / familyId / status / currentTokenHash / createdAt / expiresAt` |

上表の `/` は説明用の区切りで、実際の区切りは `|`。Token状態はACTIVE/USED、Family状態はACTIVE/REVOKED。REVOKEDでも現在Hashと履歴を保持する。Token Recordの単独ACTIVEは認証成功を意味しない。

- 初回発行は2つのKeyに同一の `PXAT` を設定する。衝突時に既存Keyを上書きしない。
- Rotation時に旧TokenをUSEDへ変更、新Tokenを同じ `PXAT` で保存、Familyの現在Hashを更新する。既存KeyのTTLは `KEEPTTL` で保持する。
- USED TokenとREVOKED Familyは最初の絶対有効期限まで残し、RedisのTTLで自然消滅する。
- Java Codecはフィールド数、最大256文字、正規UUID、Hash、正規10進数、Long範囲、状態および時間の整合性を検証する。Luaの会員IDは文字列として扱い、Long.MAX_VALUEの精度を保持する。
- Repositoryは `PEXPIRETIME` とMetadataの絶対有効期限が一致することを確認する。読み取りによるTTL延長はない。

## 4. クラス構成

| クラス | 責務 |
| --- | --- |
| RefreshTokenFamilyMetadata / RefreshTokenFamilyStatus | Familyの所有者、現在Hash、期限、ACTIVE/REVOKED |
| RefreshTokenRecord / RefreshTokenState | Tokenの所属Family、発行・有効期限、ACTIVE/USED |
| RefreshTokenLifetime | 時間範囲・精度・寿命の検証 |
| RefreshTokenV2Codec | Key生成、正規Recordのエンコード・デコード |
| RefreshTokenV2Repository | Luaによる初回発行・取得・Rotation・Family失効 |
| RefreshTokenInitialSaveStatus | 初回発行結果（SAVED、TOKEN_COLLISION、FAMILY_COLLISION、EXPIRED） |
| RefreshTokenRotationStatus / RefreshTokenRotationResult | Rotation結果および成功時の検証済み情報 |
| RefreshTokenService | 形式検証、Hash化、発行・検証・Rotation・失効、障害分類 |
| LoginService / RefreshTokenCookieFactory | 既存ログインからのv2発行・Cookie配送・失敗時のFamily失効 |

Lua Script（`backend/src/main/resources/redis/`）：

- `issue-refresh-token-v2.lua`
- `find-refresh-token-v2.lua`
- `rotate-refresh-token-v2.lua`
- `revoke-refresh-family-v2.lua`

## 5. 発行・検証・Rotation・失効

| Serviceメソッド | 戻り値 | 処理 |
| --- | --- | --- |
| `issueRefreshToken(Long userId)` | IssuedRefreshToken | 新FamilyとTokenを発行し、保存成功後に原文を返す |
| `verifyRefreshToken(String tokenValue)` | VerifiedRefreshToken | ACTIVE Family、現在Hash、ACTIVE Token、期限・TTLを検証 |
| `rotateRefreshToken(String tokenValue)` | RotatedRefreshToken | 原子的Rotation成功後に会員IDと新Tokenを返す（#85） |
| `revokeRefreshToken(String tokenValue)` | boolean | 指定TokenのFamilyをREVOKEDへ変更。今回変更した場合true |

初回発行はHash衝突時に同じFamily ID、Family ID衝突時に新しいUUIDを使用し、最大3回試行する。Rotationは候補Hash衝突のみ最大3回試行する。初回発行・Rotation後の時間条件をServiceでも確認する。

RepositoryはTokenの予備読み取りでFamilyを特定するが、それだけでは認証を許可しない。find ScriptでToken、Family、絶対有効期限を原子的に取得し検証する。Rotation・失効のScriptでも両Recordを再検証する。

```mermaid
flowchart TD
    A[旧TokenとFamilyを取得・検証] --> B{期限内か}
    B -->|No| X[拒否]
    B -->|Yes| C{Family ACTIVEか}
    C -->|No| X
    C -->|Yes| D{Token状態と現在Hashが整合するか}
    D -->|No| Y[内部障害 Fail Closed]
    D -->|Yes| E{旧Token USEDか}
    E -->|Yes| F[Family REVOKED・REUSE_DETECTED]
    E -->|No| G{新Hashが存在するか}
    G -->|Yes| H[TOKEN_COLLISION]
    G -->|No| I[旧Token USED]
    I --> J[新Token ACTIVE・元の期限]
    J --> K[Familyの現在Hash更新]
    K --> L[ROTATED]
```

不正形式、存在しないToken、期限切れ、失効済み、未来発行のTokenを拒否する。通常の検証でUSED Tokenを拒否してもFamilyを変更しない。USED TokenをRotationに提示した場合にReuse Detectionを行い、候補Hash衝突より優先して該当Familyを失効する。失効済みFamilyや存在しないTokenの失効操作はfalseとなる。不整合や通信障害は例外とする。

## 6. 同時実行・部分書き込み・障害

Redis Luaは他のコマンドと交差せず実行されるが、エラー発生時の書き込みRollbackは保証しない。そのため旧TokenをUSEDにしてから新Tokenを保存し、最後にFamilyの現在Hashを更新する。現在Hashと状態の不一致を拒否し、途中まで書き込まれた旧Token・新Tokenを認証成功として扱わない。初回発行の孤立TokenもFamily欠落により拒否する。保存されたRecordには絶対期限を設定する。

同一Tokenへの32件の同時Rotationでは1件がROTATED、1件がREUSE_DETECTED、残り30件がREVOKEDとなり、最終的に全Tokenが利用不能になることを実Redisで検証した。別Familyへの影響はない。Rotationと失効が競合しても最終状態はREVOKED。応答消失や正規クライアントの重複リクエストでも再ログインが必要になる場合がある。FrontendのSingle Flight、タブ間協調、リトライ制御は公開API実装後に検討する。

| 結果・障害 | Serviceでの処理 |
| --- | --- |
| INVALID / EXPIRED / REVOKED / REUSE_DETECTED | AUTH_REFRESH_TOKEN_INVALID（401） |
| Redis接続・タイムアウト等 | AUTH_REFRESH_TOKEN_UNAVAILABLE（503） |
| データ不整合・不明応答・試行上限・処理中の期限切れ等 | AUTH_REFRESH_TOKEN_OPERATION_FAILED（500） |

上記は内部ErrorCodeの定義であり、公開更新APIのHTTP検証結果ではない。例外クラス名のみをServiceでログ出力し、元の例外Cause・Message・Token原文・Hashを外部に伝播しない。IssuedRefreshTokenのtoStringは原文を伏せる。全ログ経路やシリアライズでの機密保護を保証するものではない。

## 7. v1からの移行と既存APIとの連携

`RefreshTokenService` はv2 Repositoryのみを使用する。旧 `auth:refresh-token:v1:` Keyは認証に使用せず、一括削除や自動移行を行わない。既存TTLに従い自然消滅する。旧Refresh Tokenからの継続利用はできず、再ログインが必要となる。旧Repositoryとそのテストは現時点で保持する。

`POST /api/auth/login` は従来通りAccess TokenをJSON、Refresh TokenをHttpOnly Cookieで返す。CookieはPath=/api/auth、SameSite=Lax、Secureデフォルトtrue、Max-Ageは残存秒数。Cookie生成等の失敗時は対象Familyの失効を試みる。失効に失敗してもログイン成功を返さない。

`GET /api/auth/me` のJWT認証はRefresh TokenのRedis管理に依存しない。Family失効は既発行Access Tokenを即時失効させない（JWTの期限・現在のDB会員状態による検証は従来通り）。v1→v2切替を伴う混在デプロイではセッション互換性を別途検討する。

## 8. 最終テスト結果

2026-12-14、Commit `ad20ff5` におけるローカル集計。PR CIとは区別する。

| 項目 | 結果 |
| --- | ---: |
| Test classes | 87 |
| Total | 1616 |
| Passed | 1616 |
| Failures | 0 |
| Errors | 0 |
| Skipped | 0 |
| 成功率 | 100.00% |
| Issue #64との差 | +231件 / +10クラス |

| 項目 | カバー済み | 全体 | 未実行 | カバレッジ |
| --- | ---: | ---: | ---: | ---: |
| Instruction | 6653 | 6778 | 125 | 98.16% |
| Branch | 678 | 708 | 30 | 95.76% |
| Line | 1511 | 1543 | 32 | 97.93% |
| Complexity | 670 | 702 | 32 | 95.44% |
| Method | 331 | 333 | 2 | 99.40% |
| Class | 107 | 107 | 0 | 100.00% |

### 8.1 Issue #67での追加テスト

| Commit | 内容 | 増分 | 累計（Backend全体） |
| --- | --- | ---: | ---: |
| 基準 | Issue #64 | — | 1385 |
| 1 | Family Metadata・状態モデル | +64 | 1449 |
| 2 | v2発行・保存・検証 | +58 | 1507 |
| 3 | Rotation・Reuse Detection | +39 | 1546 |
| 4 | Service・既存ログイン連携 | +24 | 1570 |
| 5 | 同時実行・防御的検証 | +33 | 1603 |
| 6 | 境界値・実Redis期限・異常状態 | +13 | 1616 |
| 合計 | | +231 | 1616 |

Commit 6の最終集計に基づく増分。主な最終テストクラス：

| テストクラス | 成功 / 全体 |
| --- | ---: |
| RefreshTokenFamilyMetadataTest | 37/37 |
| RefreshTokenRecordTest | 27/27 |
| RefreshTokenV2CodecTest | 26/26 |
| RefreshTokenV2RepositoryUnitTest | 41/41 |
| RefreshTokenV2RepositoryIntegrationTest | 30/30 |
| RefreshTokenRotationServiceTest | 17/17 |
| RefreshTokenServiceTest | 26/26 |
| RefreshTokenServiceValidationTest | 39/39 |
| RefreshTokenServiceSecurityTest | 9/9 |
| RefreshTokenServiceIntegrationTest | 15/15 |
| RefreshTokenV2RepositoryConcurrencyTest | 5/5 |
| RefreshTokenV2RepositoryDefensiveTest | 28/28 |
| RefreshTokenV2RepositoryBoundaryTest | 4/4 |
| RefreshTokenV2RepositoryExpirationIntegrationTest | 9/9 |
| LoginIntegrationTest | 18/18 |
| SignupIntegrationTest | 7/7 |
| JwtAuthenticationIntegrationTest | 13/13 |

実Redisで絶対期限・複数回Rotation・自然消滅・Family破損・部分書き込み状態（実際の障害注入ではなく状態再現）・最大Long会員ID・同時実行・別Family独立性を確認した。

### 8.2 主要クラスのCoverage

| クラス | Instruction | Branch | Line |
| --- | ---: | ---: | ---: |
| RefreshTokenV2Repository | 100.00% | 100.00% (100/100) | 100.00% |
| RefreshTokenV2Codec | 100.00% | 100.00% (20/20) | 100.00% |
| RefreshTokenService | 100.00% | 95.56% (43/45) | 100.00% |
| RefreshTokenFamilyMetadata | 100.00% | 100.00% | 100.00% |
| RefreshTokenLifetime | 100.00% | 100.00% | 100.00% |
| RefreshTokenRotationResult | 100.00% | 100.00% | 100.00% |
| RefreshTokenCookieFactory | 100.00% | 100.00% | 100.00% |
| LoginService | 100.00% | 100.00% | 100.00% |

`RefreshTokenService.java` の86行・167行に各1つ未実行Branchが残る。Enum switchの全定義値に対するテストは実施済みであり、コンパイラ生成の分岐である可能性があるが未確定。Coverageのためだけの実装変更は行わない。JaCoCoはJavaを計測し、Luaの全分岐やセキュリティの完全性を保証しない。

### 8.3 再現コマンド

```bash
cd backend
./gradlew spotlessCheck
./gradlew test --tests "*RefreshToken*"
./gradlew clean build jacocoTestReport
```

Testcontainers用Docker環境が必要。レポートは `build/test-results/test/` および `build/reports/jacoco/test/`。

## 9. 制約事項・後続課題

- 公開Refresh APIはIssue #85、Logout APIはIssue #92で実装済み。
- Refresh Tokenの自動再送信・重複更新を避けるFrontend設計、公開APIの実環境検証が必要。
- Strict Rotationでは正常な競合・応答消失でもFamilyが失効し得る。Grace Periodは導入しない。
- Family期限まで履歴が残るため、更新頻度に応じたRedisメモリ容量、Eviction・永続化・障害復旧・本番運用を別途検討する。Redis Clusterは対象外。
- Access Token即時失効、全端末失効、Google手動連携、テナント・店舗認可、安全な所有権回復は後続課題。
- 本番HTTPS、Cookie、Origin、ログおよび分散攻撃対策を別途確認する。

## 10. 関連資料

- [旧v1設計・実装記録（#60）](refresh-token.md)
- [会員・認証API設計書](api-design.md)
- [Localログイン設計・実装ガイド](local-login.md)
- [JWT認証設計・実装ガイド](jwt-authentication.md)
- [Auth実装](../../backend/src/main/java/com/sisa/domain/auth/)
- [Redis Lua Script](../../backend/src/main/resources/redis/)
- [Authテスト](../../backend/src/test/java/com/sisa/domain/auth/)
- [README](../../README.md)

<!-- issue67-docs:v1 -->

## 11. Issue #85との連携

`RotatedRefreshToken` は会員IDと新しい `IssuedRefreshToken` を保持する。`RefreshService` は原子的Rotation後に現在の会員状態を再確認し、Access Token発行とCookie更新を行う。失敗時のFamily失効補償・CSRF・IP制限・HTTP応答・最新計測は [Refresh Token更新API設計・実装ガイド](refresh-api.md) を参照する。第8章のIssue #67計測値は履歴として保持する。

<!-- issue85-docs:v1 -->

## 12. Issue #92との連携

LogoutServiceは既存の `revokeRefreshToken` を再利用する。

ACTIVE Tokenに加えてUSED Tokenからも対象Familyを失効する。
Token Recordの即時削除やFamilyの絶対期限延長は行わない。
別のFamilyは同一会員の場合でも維持する。

新しいToken用Redis KeyやLua Scriptは追加しない。
Strict Rotation、Reuse DetectionおよびFail Closedを維持する。

詳細：[ログアウトAPI設計・実装ガイド](logout-api.md)。

<!-- issue92-docs:v1 -->

## Issue #100：GoogleセッションのRotation

Googleログイン後のRefresh Tokenについて、同一Family・絶対有効期限の維持、旧TokenのUSED化、再利用によるFamily失効をGoogleLoginIntegrationTestで検証済み。Local・Googleの認証方式によりRotationポリシーを変えない。

詳細：[Google認証設計・実装ガイド](google-authentication.md)。

<!-- issue100-docs:v1 -->
