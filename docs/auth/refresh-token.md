# Refresh Token設計・実装ガイド（Issue #60・v1履歴）

> **現在の実装はv3です。** Issue #67のv2 Family管理を基礎としてIssue #116でscope・tenantIdを追加しました。現在の仕様は [Refresh Token Rotation設計・実装ガイド](refresh-token-rotation.md) を参照してください。以下はIssue #60時点のv1設計・計測記録と後続Issue当時の連携履歴です。v1/v2 Repositoryとテストは保持しますが、現在のServiceは使用しません。旧Keyは既存TTLで自然失効し、再ログインが必要です。

## 1. 基本情報

| 項目 | 内容 |
| --- | --- |
| プロジェクト | Tsunagu-Work |
| ドメイン | Auth |
| 関連Issue | #60（Access Token基盤：#56） |
| テスト計測日 | 2026-12-13 |
| 保存先 | Redis |
| Token形式 | Opaque Token |

## 2. 目的と対象範囲

LocalログインおよびGoogle OAuth2 / OIDCから共通利用するRefresh Tokenの内部発行・保存・検証・個別失効基盤を提供する。既存のAccess Token基盤とは独立したToken形式を採用する。

本Issueでは公開更新API、ログイン、JWT認証Filter、Rotation、Reuse Detection、Family一括失効、ログアウトおよびブラウザへの配送を実装しない。既存の公開API、CSRF設定、Rate Limiting、MySQLスキーマは変更しない。

## 3. Tokenポリシー

| 項目 | 設定 |
| --- | --- |
| 乱数 | SecureRandom、32バイト（256ビット） |
| エンコード | Base64 URL-safe、Paddingなし、43文字 |
| 形式検証 | 許容文字・長さ・再エンコード一致による正規形式確認 |
| Hash | Token文字列のUS-ASCIIバイト列に対するSHA-256 |
| Hash表現 | HexFormat、64文字の小文字16進数 |
| TTL | デフォルト7日、1秒〜7日の整数秒 |
| 時刻 | UTC Clock、Instantの精度を保持 |
| Clock Skew | なし |
| Family ID | UUID.randomUUID()、発行呼び出しごとに独立 |
| 衝突時 | 最大3回保存試行、同じFamily IDを使用 |
| Redis障害 | Fail Closed、自動再試行なし |

高エントロピーのTokenを採用するため、専用HMAC秘密鍵を追加しない。Hashは暗号化ではなく、Token原文はRedis・MySQLに保存しない。

## 4. 設定

`application.yaml` および `application-test.yaml`：

```yaml
app:
  auth:
    refresh-token:
      ttl: 7d
```

`RefreshTokenProperties` はBean Validationで未設定、不正な範囲、小数秒を拒否する。`RefreshTokenConfig` は `refreshTokenSecureRandom` Beanを登録する。時刻はIssue #56の `jwtClock` BeanをQualifierで再利用する。

新規環境変数、追加ライブラリ、Flyway migrationは不要である。既存のRedis接続設定およびJWT秘密鍵設定は引き続き必要である。

## 5. クラス構成

| クラス | 責務 |
| --- | --- |
| RefreshTokenProperties | TTL設定・バリデーション |
| RefreshTokenConfig | Properties有効化・SecureRandom Bean |
| RefreshTokenGenerator | 乱数生成・正規Token形式検証 |
| RefreshTokenHasher | SHA-256 Hash生成 |
| RefreshTokenMetadata | 会員ID・Family ID・時刻の整合性、TTL算出 |
| RefreshTokenRepository | Redis保存・取得・削除、JSON厳格検証 |
| RefreshTokenService | 発行・検証・個別失効、障害分類 |
| IssuedRefreshToken | Token原文・Family ID・発行日時・有効期限 |
| VerifiedRefreshToken | 会員ID・Family ID・発行日時・有効期限（原文・Hashなし） |
| AuthErrorCode | Refresh Tokenエラー定義 |

Lua Script：`backend/src/main/resources/redis/find-refresh-token.lua`。

## 6. Redisデータ設計

### 6.1 KeyとValue

```text
auth:refresh-token:v1:{tokenHash}
```

Redis StringのValueは以下の4項目のJSONとする（例示値）。

```json
{
  "userId": 1,
  "familyId": "550e8400-e29b-41d4-a716-446655440000",
  "issuedAt": "2026-12-13T07:00:00Z",
  "expiresAt": "2026-12-20T07:00:00Z"
}
```

Jackson 3でJSONを生成し、取得時はサイズ上限1024文字、4項目の構造、型、Long範囲、正規UUID、時刻、TTL範囲を検証する。重複フィールド、余分なJSON、未知フィールド等を拒否する。

### 6.2 Repository操作

| メソッド | 戻り値 | 処理 |
| --- | --- | --- |
| `save(hash, metadata)` | boolean | SET NXとTTLを原子的に設定。既存Keyは上書きしない |
| `find(hash)` | Optional | LuaでPTTLとGETを原子的に確認し、JSONを検証する |
| `delete(hash)` | boolean | 個別Keyの削除。未存在はfalse |

`find-refresh-token.lua` はPTTLが-2または0ならMISSING、-1ならエラー、正のTTLならGETを行う。TTLを延長しない。予期しない戻り値や不正なデータを認証成功として扱わない。

保存時のTTLはMetadataの発行日時と有効期限の差から算出する。Redisの相対TTLと絶対有効期限は通信・処理遅延によって一致しない場合があるため、検証時に両方を確認する。

## 7. 発行フロー

```mermaid
flowchart TD
  A[会員ID検証] --> B[Family ID生成]
  B --> C[Token生成とHash化]
  C --> D[Metadata生成]
  D --> E[Redis SET NXとTTL]
  E --> F{保存成功}
  F -->|Yes| G{有効期限内}
  G -->|Yes| H[IssuedRefreshToken返却]
  G -->|No| I[内部エラー]
  F -->|No| J{試行回数上限未満}
  J -->|Yes| C
  J -->|No| I
```

`issueRefreshToken(Long userId)` はnull・非正のIDを拒否する。会員存在・ACTIVE状態の確認は呼び出し側の責務である。Redis保存成功後に限り発行結果を返す。発行中に期限切れとなった場合は返却せず失敗する（保存されたKeyはTTLで消滅する）。通信障害時に保存結果が不明な場合もTokenを返さず、安易に再試行しない。

## 8. 検証・個別失効フロー

```mermaid
flowchart TD
  A[Token受領] --> B{正規形式}
  B -->|No| X[401 INVALID]
  B -->|Yes| C[SHA-256 Hash]
  C --> D[Redis KeyとTTL確認]
  D --> E{Metadata存在}
  E -->|No| X
  E -->|Yes| F{時刻条件成立}
  F -->|No| X
  F -->|Yes| G[VerifiedRefreshToken]
```

時刻条件は `issuedAt <= now < expiresAt`。発行時刻と等しい場合は許可し、期限と等しい場合は拒否する。未来発行、未存在、失効済みは拒否する。Redis TTLが残っていてもMetadataが期限切れなら拒否する。

`revokeRefreshToken(String)` は形式検証、Hash化、Redis削除を行う。削除成功はtrue、未存在はfalse。不正形式・通信障害・内部障害は例外となる。Metadataの期限切れや破損があっても、個別Keyの削除自体は可能である。

## 9. エラー処理・機密情報保護

| HTTP Status | Error Code | 条件 |
| ---: | --- | --- |
| 401 | AUTH_REFRESH_TOKEN_INVALID | 不正形式、未存在、失効、時刻条件不成立 |
| 503 | AUTH_REFRESH_TOKEN_UNAVAILABLE | Redis接続・タイムアウト・対象の通信障害 |
| 500 | AUTH_REFRESH_TOKEN_OPERATION_FAILED | JSON・データ不整合、予期しない障害、衝突試行上限 |

不正な内部発行引数はIllegalArgumentException。上記HTTP Statusは定義上の値で、専用公開APIはまだない。

Serviceは障害の種類を分類し、元の例外Message・Cause・Stack Traceを外部に伝播させず、ログには例外クラス名を出力する。`IssuedRefreshToken.toString()` は原文をREDACTEDとする。検証結果は原文・Hashを保持しない。これらは全てのログ経路やJSON直列化での秘密保護を保証するものではない。HTTP DTO、Cookie、ログ設定は後続Issueで確認する。

## 10. テスト設計

- 設定値・Token形式・SHA-256固定ベクトル・Metadataの境界値。
- RedisのTTL付き原子的保存、JSON厳格検証、取得・削除、異常データ拒否。
- 発行成功、複数Family、衝突再試行、試行上限、発行中期限切れ。
- 検証時刻の境界、未発行・失効済みToken、個別失効、エラー分類。
- 実Redis（Testcontainers）とSpring Beanによる発行・検証・失効、TTL非延長、複数セッション、32件の同時発行・同一Hashの競合、Redis停止時のFail Closed。
- Serviceのログ・例外に原文・Hashを含めないこと、既存認証機能の回帰テスト。

## 11. テスト結果・カバレッジ

2026-12-13のローカルGradle XMLとJaCoCo XMLから集計した値。CI結果とは区別する。

### 11.1 バックエンド全体

| 項目 | 結果 |
| --- | ---: |
| Total | 1102 |
| Passed | 1102 |
| Failures | 0 |
| Errors | 0 |
| Skipped | 0 |
| 成功率 | 100.00% |

| 項目 | カバー済み | 全体 | 未実行 | カバレッジ |
| --- | ---: | ---: | ---: | ---: |
| Instruction Coverage | 4429 | 4514 | 85 | 98.12% |
| Branch Coverage | 431 | 450 | 19 | 95.78% |
| Line Coverage | 998 | 1022 | 24 | 97.65% |
| Complexity Coverage | 451 | 472 | 21 | 95.55% |
| Method Coverage | 237 | 239 | 2 | 99.16% |
| Class Coverage | 78 | 78 | 0 | 100.00% |

### 11.2 Refresh Token関連テスト

| テストクラス | 成功 / 全体 |
| --- | ---: |
| `IssuedRefreshTokenTest` | 3/3 |
| `RefreshTokenConfigTest` | 2/2 |
| `RefreshTokenGeneratorTest` | 21/21 |
| `RefreshTokenHasherTest` | 14/14 |
| `RefreshTokenMetadataTest` | 19/19 |
| `RefreshTokenPropertiesTest` | 18/18 |
| `RefreshTokenRepositoryIntegrationTest` | 13/13 |
| `RefreshTokenRepositoryUnitTest` | 51/51 |
| `RefreshTokenServiceIntegrationTest` | 13/13 |
| `RefreshTokenServiceSecurityTest` | 7/7 |
| `RefreshTokenServiceTest` | 23/23 |
| `RefreshTokenServiceValidationTest` | 39/39 |
| `VerifiedRefreshTokenTest` | 2/2 |
| 合計 | 225/225 |

### 11.3 Refresh Token関連クラス

| クラス | Instruction | Branch | Line |
| --- | ---: | ---: | ---: |
| RefreshTokenConfig | 100.00% | N/A | 100.00% |
| RefreshTokenProperties | 100.00% | 100.00% | 100.00% |
| RefreshTokenGenerator | 100.00% | 100.00% | 100.00% |
| RefreshTokenHasher | 79.41% | 100.00% | 77.78% |
| RefreshTokenMetadata | 100.00% | 100.00% | 100.00% |
| RefreshTokenRepository | 97.72% | 97.22% | 97.14% |
| RefreshTokenService | 100.00% | 100.00% | 100.00% |
| IssuedRefreshToken | 100.00% | N/A | 100.00% |
| VerifiedRefreshToken | 100.00% | N/A | 100.00% |

N/Aは対象分岐なし。JavaのJaCoCo計測でありLua Scriptは直接計測しない。

### 11.4 未実行箇所

| ファイル | 行 | 未実行Instruction | 未実行Branch |
| --- | ---: | ---: | ---: |
| `RefreshTokenHasher.java` | 31 | 1 | 0 |
| `RefreshTokenHasher.java` | 33 | 6 | 0 |
| `RefreshTokenRepository.java` | 128 | 1 | 0 |
| `RefreshTokenRepository.java` | 130 | 5 | 0 |
| `RefreshTokenRepository.java` | 145 | 0 | 1 |

SHA-256未提供時およびJSON直列化例外等の防御的処理を含む。高いCoverageはセキュリティの完全性を保証しない。最終Docker起動結果およびPR CIは別途確認する。

## 12. 制約事項・後続課題（v1時点の記録）

- JWT認証Filter、SecurityContext、保護APIでの会員状態確認はIssue #64で実装済み。Localログインとその会員状態確認・試行制限はIssue #62で実装済み。
- Refresh Token更新API、原子的なRotation、Reuse Detection、Family単位の失効および最大セッション期間。
- ログアウト・全端末失効・本番HTTPS・CookieおよびCSRF方針の追加検証。ログイン時のCookie配送はIssue #62で実装済み。
- 個別失効は既発行Access Tokenの即時失効を意味しない。検証と削除は独立した処理であり、競合を含めた安全な更新は後続の原子的Rotationで実装する。
- Googleアカウント手動連携、テナント・店舗の認可、安全な所有権回復およびアカウント列挙対策。Google ID TokenによるログインとRefresh Token発行は#100で実装済み。

必要なセキュリティ対策が完了するまでは開発・テスト環境での利用を前提とし、Rotation・Reuse Detection実装前に公開更新APIを提供しない。

## 13. 関連資料

- [会員・認証API設計書](api-design.md)
- [JWT Access Token設計・実装ガイド](jwt-access-token.md)
- [認証関連API Rate Limiting設計・実装ガイド](rate-limiting.md)
- [Token実装](../../backend/src/main/java/com/sisa/domain/auth/token/)
- [Auth Service](../../backend/src/main/java/com/sisa/domain/auth/service/)
- [Auth Repository](../../backend/src/main/java/com/sisa/domain/auth/repository/)
- [Redis Lua Script](../../backend/src/main/resources/redis/find-refresh-token.lua)
- [Authテスト](../../backend/src/test/java/com/sisa/domain/auth/)
- [README](../../README.md)

## 14. Issue #62との連携

Localログイン成功後に `LoginService` が `issueRefreshToken` を呼び出す。`RefreshTokenCookieFactory` はHttpOnly、SameSite=Lax、Path=/api/auth、Secureデフォルトtrue、残存秒数のMax-Ageで配送する。Cookie生成等の失敗時は個別失効を試みる。Issue #62時点では公開更新API・Rotation・Reuse Detectionは未実装であった。現在はIssue #67で内部Rotation等、Issue #85で公開更新APIを実装済み。第11章のIssue #60計測記録は保持する。

- [Localログイン設計・実装ガイド](local-login.md)

## 15. Issue #64との連携

保護APIのAccess Token認証はRedis Refresh Token管理基盤に依存しない。Opaque Refresh TokenをBearer Access Tokenとして受け付けない。Issue #64時点では更新API・Rotation・Reuse Detection・Family一括失効は後続課題であった。内部基盤の現在仕様はIssue #67のガイドを参照する。

- [JWT認証設計・実装ガイド](jwt-authentication.md)

<!-- issue64-docs:v1 -->

## 16. Issue #67との連携

v2への移行により個別Key削除からFamily単位の失効へ変更した。旧v1 Tokenは受け付けず元のTTLで消滅する。詳細は [v2設計・実装ガイド](refresh-token-rotation.md)。

<!-- issue67-docs:v1 -->

現在の公開更新APIの仕様・検証結果は [Refresh Token更新API設計・実装ガイド](refresh-api.md) を参照する。

<!-- issue85-docs:v1 -->

## Issue #100：Googleログインセッション

Issue #100時点ではGoogleログインも共通LoginSessionIssuerを使用し、v2 Refresh Token・Familyを発行した。Issue #116以降はv3 ACCOUNT Familyを発行する。GoogleのTokenをRefresh Tokenとして保存・利用しない。既存の絶対有効期限、Hash保存、Rotation、Reuse Detection、Family失効を適用する。

詳細：[Google認証設計・実装ガイド](google-authentication.md)。

<!-- issue100-docs:v1 -->
