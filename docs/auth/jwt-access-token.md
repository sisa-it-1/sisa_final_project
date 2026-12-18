# JWT Access Token設計・実装ガイド

> Issue #116対応：現在のJWT発行・検証仕様を記載する。第11章の計測値および過去Issueの実装経緯は当時の記録である。

## 1. 基本情報

| 項目 | 内容 |
| --- | --- |
| プロジェクト | Tsunagu-Work |
| ドメイン | Auth |
| 関連Issue | #56 |
| テスト計測日 | 2026-12-13 |
| ライブラリ | Spring Security OAuth2 JOSE / Nimbus JOSE + JWT |
| アルゴリズム | HS256 |

## 2. 目的と実装範囲

LocalログインおよびGoogle OAuth2 / OIDC認証から共通利用するAccess Tokenの発行・検証基盤を提供する。Spring Bootの依存関係管理を使用し、`spring-security-oauth2-jose` のバージョンは個別指定しない。

Issue #56は内部コンポーネントの実装を対象とした。Issue #116でACCOUNT / TENANT ScopeとTenant Contextを追加した。会社選択・切替・解除APIはIssue #134で実装済み。Access Tokenの即時失効は未実装である。会社所属・店舗権限は業務側で検証する。既存CSRF設定は維持する。

## 3. JWTポリシー

| 項目 | デフォルト値・仕様 |
| --- | --- |
| Algorithm | HS256 |
| Header Type | JWT |
| Issuer | tsunagu-work |
| Audience | tsunagu-work-api |
| TTL | 15分（900秒） |
| Clock Skew | 30秒 |
| Subject | 正のLong会員IDの文字列 |
| JWT ID | UUID正規文字列（小文字） |
| Token Use | access |
| 伝送方式 | Authorization: Bearer |
| MySQL / RedisへのAccess Token保存 | なし |

JWTは署名されるが暗号化されない。TENANTの場合のみ現在の会社IDを `tenant_id` に含める。メールアドレス、パスワード、認証コード、秘密鍵、店舗IDおよび役割・業務権限はClaimに含めない。

### 3.1 Header

```json
{
  "alg": "HS256",
  "typ": "JWT"
}
```

### 3.2 Claim

| Claim | 型 | 意味 |
| --- | --- | --- |
| sub | String | 会員ID（先頭ゼロなし、1〜Long.MAX_VALUE） |
| iss | String | 発行者 |
| aud | Array of String（発行時） | 対象API |
| iat | NumericDate | 発行日時（秒） |
| exp | NumericDate | 有効期限（秒） |
| jti | String | JWT ID |
| token_use | String | access固定 |
| scope | String | ACCOUNT / TENANT |
| sid | String | Refresh Token Family ID（正規UUID小文字） |
| tenant_id | String（TENANTのみ） | 正規化された正のLong会社ID |

検証時のAudienceは設定値を含むことを要求する。複数のAudienceを含むJWTも許容する。発行PayloadはACCOUNTで9項目、TENANTで10項目。ACCOUNTでは `tenant_id` Claim自体が存在してはならず、nullも拒否する。TENANTでは正のLongの正規文字列を必須とする。scope・sidの欠落や不正値、旧形式のJWTは拒否する。jtiは発行ごとに変わり、sidは同一Family内で維持する。

## 4. 設定および秘密鍵

```yaml
app:
  auth:
    jwt:
      secret: ${JWT_ACCESS_TOKEN_SECRET}
      issuer: tsunagu-work
      audience: tsunagu-work-api
      access-token-ttl: 15m
      clock-skew: 30s
```

`JwtProperties` はBase64デコード後の鍵長32バイト以上、空白のないIssuer・Audience、TTL 1秒〜1時間、Clock Skew 0〜60秒（いずれも整数秒）、Clock SkewがTTL未満であることを検証する。

```bash
openssl rand -base64 32
```

```dotenv
JWT_ACCESS_TOKEN_SECRET=生成した秘密鍵
```

ルートの `.env` に追加する。IntelliJ IDEAから直接起動する場合は実行構成の環境変数にも設定する。ComposeではBackendへ自動で渡される。既存の `.env` を上書きしない。

メール認証用・Rate Limiting用の鍵と共用しない。同じTokenを検証するBackend間では同じJWT鍵を使用する。秘密鍵をGit・ログ・チャットに出力しない。テスト固定鍵を実運用に使用しない。鍵の変更により旧Tokenは検証不能となる。段階的な鍵Rotationは未実装である。

## 5. クラス構成

| パッケージ | クラス | 責務 |
| --- | --- | --- |
| auth.config | JwtProperties | 設定値とBean Validation、秘密鍵の文字列表現を秘匿 |
| auth.config | JwtConfig | UTC Clock・SecretKey・Encoder・DecoderのBean登録 |
| auth.jwt | JwtTokenProvider | 発行・検証および例外変換 |
| auth.jwt | AccessTokenClaimsValidator | Header・Claim・時刻検証 |
| auth.jwt | IssuedAccessToken | Token原文、発行日時、有効期限 |
| auth.jwt | AccessTokenContext | TenantContextとUUIDのsessionId |
| auth.jwt | VerifiedAccessToken | 会員ID、JWT ID、発行日時、有効期限、検証済みAccessTokenContext（Token原文なし） |
| auth.error | AuthErrorCode | JWT関連のエラーコード |

`JwtConfig` は `NimbusJwtEncoder` と `NimbusJwtDecoder` をHS256に固定し、`JwtTimestampValidator` と `AccessTokenClaimsValidator` を組み合わせる。Claim変換前にiat・expの存在を確認する。

## 6. 発行フロー

```mermaid
flowchart TD
    A["呼び出し元（Localログイン処理等）"] --> B["issueAccessToken(userId, context)"]
    B --> C["正の会員IDと認証コンテキストを検証"]
    C --> D["UTC時刻を秒単位に正規化・expとUUIDを設定"]
    D --> E["JwtEncoder / HS256"]
    E --> F["IssuedAccessToken"]
```

- nullまたは0以下の会員IDはIllegalArgumentExceptionとする。
- iatはClockの時刻を秒単位へ切り捨て、expはiat + 設定TTLとする。Clock Skewをexpに加算しない。
- jtiは発行ごとにUUID.randomUUID()で生成する。
- `expiresInSeconds()` は発行時のTTLを返し、現在時刻からの残存時間ではない。
- `IssuedAccessToken.toString()` はToken原文をREDACTEDとする。
- Encoderの例外は成功に変換しない。発行前の会員存在・ACTIVE状態・パスワード検証は呼び出し側が担当する。

## 7. 検証フロー

```mermaid
flowchart TD
    A["verifyAccessToken(tokenValue)"] --> B["null・空白を拒否"]
    B --> C["JwtDecoder / HS256署名検証"]
    C --> D["Timestamp・Claim検証"]
    D --> E["VerifiedAccessToken"]
    C --> F["例外分類"]
    D --> F
    F --> G["401 不正Token / 500 内部エラー"]
```

DecoderがJWT形式および署名を検証する。Headerのalg・typ、Issuer、Audience、正のLongのSubject、正規UUIDのjti、token_use、iat・expの存在および時間条件を検証する。scope・sid・tenant_idの整合性も厳格に検証する。検証成功後にSubjectをLongへ変換し、検証済みAccessTokenContextを返す。Token原文はVerifiedAccessTokenに格納しない。

検証成功はTokenの有効性のみを示す。実際の会員の存在、ACTIVE状態、所属・権限を保証しない。DB照会やSecurityContext登録は後続処理の責務である。

## 8. 時刻の境界条件

- exp > iat
- iat <= now + Clock Skew
- exp > now - Clock Skew
- exp - iat <= 設定TTL

| 条件（デフォルト設定） | 結果 |
| --- | --- |
| expから29秒経過 | 許可 |
| expから30秒経過 | 拒否 |
| expから31秒経過 | 拒否 |
| iatが現在より30秒未来 | 許可 |
| iatが現在より31秒未来 | 拒否 |
| TTL 900秒 | 許可 |
| TTL 901秒 | 拒否 |

他の条件がすべて正常な場合の判定である。標準のTimestamp Validatorも適用される。

## 9. 例外処理

| HTTP Status | Error Code | Message |
| ---: | --- | --- |
| 401 | AUTH_ACCESS_TOKEN_INVALID | The access token is invalid or expired. |
| 500 | AUTH_ACCESS_TOKEN_VALIDATION_FAILED | Access token validation failed. |

null・空白および `BadJwtException`（Claim検証失敗を含む）は401相当とし、それ以外の想定外のRuntimeExceptionは500相当のBusinessExceptionに変換する。ライブラリの例外分類に従うため、内部原因の完全な識別を保証するものではない。

検証時の例外の原文・Causeを外部へ伝播せず、内部エラーログは例外クラス名のみを記録する。詳細な障害調査が難しくなるトレードオフがある。JWT認証FilterでのHTTPレスポンス、WWW-AuthenticateはIssue #64で実装済み。

## 10. テスト設計

| テストクラス | 主な検証内容 |
| --- | --- |
| JwtPropertiesTest | 設定値・秘密鍵長・TTL・Clock Skew・toString |
| JwtConfigTest | 実Encoder/Decoder・署名・Issuer・Audience・時刻 |
| JwtTokenProviderTest | 発行・会員ID・UUID・秒単位正規化・発行例外 |
| JwtTokenProviderValidationTest | 検証結果・無効Token・内部例外分類・Cause秘匿 |
| AccessTokenClaimsValidatorTest | Header・Claim・時刻・境界値の直接単体テスト |
| JwtTokenSecurityTest | 実署名・改ざん・署名なし・Algorithm・Claim欠落/型・ログ |
| JwtContextIntegrationTest | Spring設定バインド・Bean注入・発行と検証の連携 |

時刻の境界検証ではClock.fixed()を使用する。Spring ContextテストはJWT関連Beanの構成を対象とする。既存のAPI・Security・MySQL・Redis・SMTPのテストも全体回帰テストに含む。専用のJWTテスト用HTTP APIは作成しない。

```bash
cd backend
./gradlew spotlessCheck
./gradlew clean build jacocoTestReport
```

## 11. テスト結果・カバレッジ

2026-12-13のローカルGradle XMLおよびJaCoCo XMLから集計。以下のテスト件数はバックエンド全体であり、JWT単独のテスト件数ではない。

| 項目 | 結果 |
| --- | ---: |
| Total | 877 |
| Passed | 877 |
| Failures | 0 |
| Errors | 0 |
| Skipped | 0 |
| 成功率 | 100.00% |

### 11.1 バックエンド全体

| 項目 | カバー済み | 全体 | 未実行 | カバレッジ |
| --- | ---: | ---: | ---: | ---: |
| Instruction Coverage | 3654 | 3726 | 72 | 98.07% |
| Branch Coverage | 338 | 356 | 18 | 94.94% |
| Line Coverage | 815 | 835 | 20 | 97.60% |
| Complexity Coverage | 364 | 384 | 20 | 94.79% |
| Method Coverage | 196 | 198 | 2 | 98.99% |
| Class Coverage | 69 | 69 | 0 | 100.00% |

### 11.2 JWT関連クラス

| クラス | Instruction | Branch | Line |
| --- | ---: | ---: | ---: |
| JwtProperties | 100.00% | 100.00% | 100.00% |
| JwtConfig | 100.00% | 100.00% | 100.00% |
| JwtTokenProvider | 100.00% | 100.00% | 100.00% |
| IssuedAccessToken | 100.00% | N/A | 100.00% |
| VerifiedAccessToken | 100.00% | N/A | 100.00% |
| AccessTokenClaimsValidator | 99.47% | 97.73% | 100.00% |

N/Aは対象分岐がないことを示す。カバレッジが高いことは脆弱性がないことの保証ではない。GitHub Actionsの結果はPRで別途確認する。

## 12. 制約事項・後続課題

- Refresh Token公開更新APIはIssue #85で実装済み。ログアウトAPIはIssue #92で実装済み。Redis Refresh Token内部基盤はIssue #60、LocalログインはIssue #62、v2 Rotation・Reuse Detection・Family単位の失効はIssue #67で実装済み。Family失効は既発行Access Tokenを即時失効させない。
- Scope認可とPrincipalへのTenant Context伝播はIssue #116で実装済み。会社・店舗の実際の所属と操作権限は業務側の責務である。
- Access Tokenの即時失効機構は未実装。期限とClock Skew内では、鍵変更等を行わない限り有効なTokenが再利用され得る。
- JWT秘密鍵のRotation・管理基盤、HTTPS、ブラウザにおけるToken保管およびCSRF方針の検討。
- ログインの試行制限はIssue #62で実装済み。アカウント列挙への追加対策、安全な所有権回復等。
- 機密情報のログ検証は対象コンポーネントのテスト範囲に限定される。

必要なセキュリティ対策が完了するまで開発・テスト環境での利用を前提とする。

## 13. 関連資料

- [会員・認証API設計書](api-design.md)
- [Refresh Token設計・実装ガイド（v1履歴）](refresh-token.md)
- [Refresh Token v2設計・実装ガイド](refresh-token-rotation.md)
- [認証関連API Rate Limiting設計・実装ガイド](rate-limiting.md)
- [JWT実装](../../backend/src/main/java/com/sisa/domain/auth/jwt/)
- [JWT設定](../../backend/src/main/java/com/sisa/domain/auth/config/)
- [Authテスト](../../backend/src/test/java/com/sisa/domain/auth/)
- [README](../../README.md)

## 14. Issue #62との連携

現在はLocal・Google認証成功後に `LoginSessionIssuer` がv3 Refresh Familyを先に発行し、そのFamily IDをsidとするACCOUNTの `JwtTokenProvider.issueAccessToken(Long userId, AccessTokenContext context)` を呼び出す。Access TokenはJSONで返し、DB・Redisへ保存しない。JWT認証FilterはIssue #64で実装済み。第11章はIssue #56時点の計測記録として保持する。

- [Localログイン設計・実装ガイド](local-login.md)

## 15. Issue #64との連携

`JwtTokenProvider.verifyAccessToken` をJWT認証Filterで再利用し、検証後にMySQLの現在の会員状態を確認する。既発行Token自体の即時失効とは区別する。

- [JWT認証設計・実装ガイド](jwt-authentication.md)

<!-- issue64-docs:v1 -->

<!-- issue67-docs:v1 -->

現在の公開更新APIの仕様・検証結果は [Refresh Token更新API設計・実装ガイド](refresh-api.md) を参照する。

<!-- issue85-docs:v1 -->

## 16. Issue #92との連携

Logout APIによってRefresh Token Familyは失効するが、
既発行Access Tokenを即時失効させるものではない。

JWTの署名・Claim・時刻検証および
JWT認証時の会員状態確認を維持する。

Access Token Blacklistは本Issueの対象外である。
FrontendはLogout操作後にメモリ上のAccess Tokenを破棄する。

詳細：[ログアウトAPI設計・実装ガイド](logout-api.md)。

<!-- issue92-docs:v1 -->

## Issue #100：Google認証での利用

Google ID TokenはGoogle専用RS256 Decoderで検証する。アプリケーションのHS256 Access Tokenとは別のTokenであり、Google ID Tokenを保護APIの認証に使用しない。Local・Googleの両方式は認証後に共通LoginSessionIssuerで既存JWTを発行する。

詳細：[Google認証設計・実装ガイド](google-authentication.md)。

<!-- issue100-docs:v1 -->

## Issue #134：会社Context更新時のJWT

Context更新後もsid（Family ID）を維持し、新jti・新ContextのJWTを発行する。旧JWTは期限まで利用可能な場合があり、A→B→Aで旧Contextが再一致し得る。現行の所属・業務権限は各Domainで検証する。詳細：[会社コンテキストAPI設計・Frontend連携ガイド](tenant-context-api.md)。
