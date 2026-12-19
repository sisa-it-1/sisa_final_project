# Google認証設計・実装ガイド

## 1. 基本情報

| 項目 | 内容 |
| --- | --- |
| プロジェクト | Tsunagu-Work |
| 関連Issue | #100 |
| 実装・ローカル検証日 | 2026-12-16 |
| 対象 | Backend Google ID Tokenによる新規登録・ログイン |
| 外部認証 | Google Identity Services / OpenID Connect ID Token |
| データ管理 | MySQL、Redis |
| 実装基準 | Commit 5: 7d99608 |

本機能はGoogleが発行したID Tokenを検証し、アプリケーション独自のAccess Token・Refresh Tokenを発行する。Google APIへのアクセス権限の取得、Authorization Code交換、GoogleのAccess Token・Refresh Tokenの取得・保存は行わない。Client Secretは不要。Googleアカウントの手動連携、連携解除、パスワード追加、Frontend画面、実Googleアカウントでのブラウザー検証、本番運用は対象外。

## 2. API契約

| Method | Path | Access Token | CSRF | 成功 |
| --- | --- | --- | --- | --- |
| POST | /api/auth/google/challenge | 不要 | 必須 | 200 |
| POST | /api/auth/google/login | 不要 | 必須 | 200 |

ChallengeはBody不要。レスポンスの `nonce` と `expiresIn`（秒）を使用し、Challenge IDはHttpOnly Cookieだけで配送する。LoginはJSONの `credential`（Google ID Token、最大8192文字）およびChallenge Cookieが必要。成功時はLocalログインと同じ6フィールドの `LoginResponse`（accessToken、tokenType、expiresIn、user、scope、tenantId）を返す。scopeはACCOUNT、tenantIdはnull（省略しない）。Refresh Cookieを発行してChallenge Cookieを削除する。両APIはno-store。詳細なHTTP例とエラー一覧は [API設計書](api-design.md) 第23章を参照。

## 3. 全体処理フロー

```mermaid
sequenceDiagram
    participant F as Frontend
    participant B as Backend
    participant G as Google
    participant R as Redis
    participant D as MySQL
    F->>B: GET /api/auth/csrf
    B-->>F: CSRF Cookie + token
    F->>B: POST /api/auth/google/challenge
    B->>R: IP制限、Challenge保存
    B-->>F: nonce + expiresIn + Challenge Cookie
    F->>G: Googleログイン（nonce）
    G-->>F: credential (ID Token)
    F->>B: POST /api/auth/google/login + CSRF + Cookie
    B->>R: IP制限
    B->>G: 必要時にJWK公開鍵取得
    B->>B: RS256署名・Claim検証
    B->>R: Nonce照合とChallengeの原子的消費
    B->>D: Subject検索 / 会員登録トランザクション
    D-->>B: Commit済み会員情報
    B->>R: v3 ACCOUNT Refresh Token・Family発行
    B->>B: ACCOUNT JWT発行（sid = Family ID）
    B-->>F: Access Token + user + scope + tenantId + Refresh Cookie + Challenge削除Cookie
    F->>B: GET /api/auth/me (Bearer Access Token)
    B-->>F: 現在の会員情報
```

両POSTでRate LimitはCSRFより先に実行する。Google公開鍵取得・Challenge消費はDBトランザクション外。セッション発行は会員DB Commit後。外部サービスとDB/Redisを単一トランザクションにしない。DB登録成功後にセッション発行が失敗しても登録済み会員を削除せず、再操作時は新しいChallengeを発行する。取得済みRefresh Tokenの発行後エラー時はLoginSessionIssuerで可能な範囲の失効補償を行う。応答消失時に処理結果を断定しない。

## 4. ID Token検証

`GoogleAuthConfig` と `GoogleIdTokenVerifier` はGoogle専用NimbusJwtDecoderを使用する。既存アプリケーションのHS256 Decoderと分離し、公開鍵取得先は `https://www.googleapis.com/oauth2/v3/certs` に固定する。HTTP Redirectを追跡しない。外部接続・読み取りTimeoutは各3秒がデフォルト。

| 検証項目 | 方針 |
| --- | --- |
| 署名 | RS256のみ、Google JWKで検証 |
| iss | https://accounts.google.com または accounts.google.com |
| aud | 設定されたClient IDのみのAudience |
| azp | 存在する場合はClient IDと一致 |
| iat / exp | 必須、exp > iat、現在時刻より未来のexp |
| iat / nbf | 未来側30秒の許容、nbfが存在する場合はexpより前 |
| sub / email / nonce | 必須、型・形式・長さの検証 |
| email_verified | Boolean trueのみ |
| メール所有権 | gmail.com、または形式が妥当な署名済みhd Claimを持つアカウント |
| name | 不正・欠落時はGoogle User |

第三者メールでhd Claimがないアカウントは拒否する。hdの有無は会社・店舗所属や業務認可の根拠にしない。Googleのメールアドレスのみで既存会員を特定・連携しない。認証の最終成立にはChallengeの照合・消費も必要。Google ID Token・Nonce・Cookie・JWT・個人情報をログや永続的なFrontend Storageに出力しない。

## 5. Challenge / Nonce

| 項目 | 内容 |
| --- | --- |
| 秘密値 | 独立したSecureRandom由来の値（Base64 URL-safe、43文字） |
| Key | auth:google:challenge:v1:{SHA-256 challengeId} |
| Value | LOGIN:{SHA-256 nonce} |
| Redis型 | String |
| TTL | デフォルト5分、設定可能範囲1～300秒（整数秒） |
| 保存 | SET IF ABSENT相当、TTL付き |
| 消費 | google-challenge-consume.luaで照合と削除を原子的に実行 |
| 用途 | LOGINのみ。LINKは将来予約 |

Challenge IDとNonceの原文をRedisに保存しない。Cookie `google_auth_challenge` はPath=/api/auth/google、HttpOnly、SameSite=Lax、Domain未指定。Secureは `AUTH_REFRESH_COOKIE_SECURE` を共用する。成功時の削除Cookieは同じ属性とMax-Age=0。Cookie欠落・重複・不正は拒否。

| 結果 | Challenge状態 |
| --- | --- |
| ID Token不正、Cookie欠落 | 消費前のため既存Challengeは残る |
| Nonce不一致 | 消費しない |
| 正常認証 | 一回限り消費 |
| 消費後のDB競合、セッション発行失敗 | 復元しない |
| TTL満了、再利用 | 拒否 |

同じChallengeに対する32並行消費で1件のみ成功することを実Redisで検証済み。通信障害・不正Redis状態はFail Closed。

## 6. 会員DBとトランザクション

識別子は `(provider=GOOGLE, provider_subject=sub)`。既存Subjectの会員がACTIVEかつメール認証済みの場合だけ認証を許可し、既存メール・表示名をGoogleのClaimで上書きしない。

新規Subjectは正規化メールの重複を確認する。同一メールの既存Local会員（PENDING/ACTIVEを含む）や別Subjectの会員に自動連携しない。新規登録時は `users` と `oauth_accounts` を同一トランザクションで作成する。`users.status=ACTIVE`、`email_verified_at` はUTC時刻、`local_credentials` は作成しない。DB一意制約で並行登録を防ぎ、既知のメール・Subject重複を409として扱う。V1スキーマ・Migrationを変更しない。

## 7. 共通セッション基盤

`LoginSessionIssuer` によりLocal・Googleの両方式でv3 ACCOUNT Refresh Family（デフォルト絶対期限7日）を先に発行し、同じFamily IDをsidとするACCOUNT Access Token（HS256、デフォルト15分、Clock Skew 30秒）を発行する。JWT・Cookie生成等の失敗時は該当Familyの失効を試みる。会社選択・切替・解除APIはIssue #134で実装済みであり、Googleログイン後も同じACCOUNT/TENANT認証契約を利用する。Googleアカウント手動連携は別の後続機能である。詳細：[会社コンテキストAPI設計・Frontend連携ガイド](tenant-context-api.md)。Refresh TokenはHttpOnly Cookie（Path=/api/auth、SameSite=Lax、Secure設定共通）で配送し、JSONに含めない。`/api/auth/me` は既存Bearer認証、`/api/auth/refresh` は既存Strict Rotation、`/api/auth/logout` は対象Familyの失効を利用する。旧Refresh Token再利用時は当該Familyを失効する。Logoutで既発行Access Tokenを即時失効することはなく、外部Googleセッションも終了しない。

## 8. Security / Rate Limiting

POSTのChallenge・Loginのみ公開しJWT Filter除外とする。CSRF保護は維持する。各APIにIP単位30回/1分の独立したFixed Windowを適用し、メール単位の制限は設定しない。既存HMAC-SHA256、信頼Proxy、Lua Scriptを共用する。制限超過429とRetry-After、Redis通信障害503、内部異常500。詳細は [Rate Limiting設計](rate-limiting.md)。

## 9. 環境設定

| 環境変数 | デフォルト | 制約 |
| --- | --- | --- |
| AUTH_GOOGLE_ENABLED | false | trueで有効化 |
| AUTH_GOOGLE_CLIENT_ID | 空 | 有効時必須、Web Client ID、最大255文字 |
| AUTH_GOOGLE_CONNECT_TIMEOUT | 3s | 1～10秒、整数秒 |
| AUTH_GOOGLE_READ_TIMEOUT | 3s | 1～10秒、整数秒 |
| AUTH_GOOGLE_CHALLENGE_TTL | 5m | 1～300秒、整数秒 |
| AUTH_REFRESH_COOKIE_SECURE | true | Challenge・Refresh Cookie共通。本番はtrue |

Docker Composeはルート `.env` を使用し、Google設定をBackend環境へ渡す。`backend/.env.example` は既存のPort設定用で変更しない。IDE直接起動ではRun Configurationの環境変数に必要な値を設定する。既存のJWT・HMAC・DB・Redis設定は引き続き必要。

### ローカル検証準備（未実施手順）

Google Cloud側でWebアプリケーション用Client IDを作成し、実際にブラウザーで開くFrontend Originを許可する。Nginx経由なら例として `http://localhost:28080`。Originは実際のscheme、host、portと一致させ、localhostと127.0.0.1を混在させない。Google側のOrigin要件は設定画面で確認する。GoogleのClient IDはFrontendの初期化とBackendのaud検証に同一値を使用する。Frontend側のClient ID注入方法は実装Issueで確定する。

ルート `.env` の既存値を保持して次を追加・変更する（例）。

```dotenv
AUTH_GOOGLE_ENABLED=true
AUTH_GOOGLE_CLIENT_ID=<your-web-client-id>.apps.googleusercontent.com
AUTH_GOOGLE_CONNECT_TIMEOUT=3s
AUTH_GOOGLE_READ_TIMEOUT=3s
AUTH_GOOGLE_CHALLENGE_TTL=5m
# ローカルHTTPのみ必要に応じてfalse。本番で使用しない。
AUTH_REFRESH_COOKIE_SECURE=false
```

```bash
docker compose config --quiet
docker compose up -d --build --wait --wait-timeout 180
docker compose ps
```

既存 `.env` を上書きしない。秘密値をGitに登録しない。Google無効時の正常なLocal認証を維持する。

## 10. Frontend連携契約（Backend基準）

1. 既存CSRF取得・付与処理を使用し、同一OriginでCookieを扱う。
2. Challenge APIを呼び出し、返されたnonceと期限を取得する。CookieをJavaScriptで読み取らない。
3. Google Identity Servicesの初期化に設定済みClient IDと取得したnonceを使用する。Googleのcredentialを受領する。
4. Login APIへcredentialを送信する。HttpOnly Cookieはブラウザーに委ねる。Google credentialをLocal Storage等へ保存しない。
5. 正常応答はscopeとtenantIdを含めて認証状態管理へ統合し、既存Refresh・Logoutフローを再利用する。Google ID Tokenを業務Bearerに使用しない。
6. Challenge期限切れ・再利用・Nonce不一致・応答消失後の再操作では、新しいChallengeを発行しGoogle認証をやり直す。古いcredentialを無条件に再送しない。

複数タブや同時Challenge発行では同名Cookieが置き換わり得るため、認証操作を多重起動しない設計を検討する。409は既存会員との自動統合を行わず、既存方式でのログイン等を案内する。429はRetry-Afterに従う。503・500・通信切断は自動無限再試行せず適切なメッセージを案内する。Google連携済み会員のテストデータは手動連携APIの完成を意味しない。

## 11. クラス構成

| クラス | 責務 |
| --- | --- |
| GoogleAuthConfig / GoogleAuthProperties | 専用Decoderと環境設定 |
| GoogleChallengeProperties | Challenge TTL検証 |
| GoogleIdTokenVerifier / GoogleIdentity | ID Token検証、検証済みClaim |
| GoogleChallengeSecrets / GoogleChallengeCookie | 秘密値生成・Hash・Cookie |
| GoogleChallengeRepository / GoogleChallengeService | Redis Challenge管理 |
| GoogleAuthenticationService | 検証・消費・DB認証の順序制御 |
| GoogleAuthenticationTransactionService | DBトランザクション |
| GoogleLoginController / GoogleLoginService | HTTP契約、認証・セッション発行 |
| LoginSessionIssuer | 共通JWT・Refresh Cookie発行 |
| PublicApiEndpoints / AuthRateLimitFilter | Security公開範囲・IP制限 |

## 12. テスト結果

2026-12-16、Commit 5のローカル環境で `./gradlew clean test jacocoTestReport spotlessCheck --console=plain` を実行しBUILD SUCCESSFUL。JUnit XMLファイル名から分類（DisplayNameでは分類しない）。

| 範囲 | クラス数 | 全件数 | 成功 | 失敗・Error | Skip |
| --- | ---: | ---: | ---: | ---: | ---: |
| Backend全体 | 124 | 2155 | 2154 | 0 | 1 |
| Auth Domain | 100 | 1826 | 1826 | 0 | 0 |
| Global Security | 7 | 226 | 226 | 0 | 0 |
| Auth + Security | 107 | 2052 | 2052 | 0 | 0 |
| Google名のAuthテスト | 16 | 255 | 255 | 0 | 0 |

Skipは `AzureTranslationClientIntegrationTest` の実Azure接続テスト1件のみ。Google専用テスト分類はAuthパッケージのGoogleで始まるテストクラスを対象とし、Rate Limit・共通Sessionの関連テストは別分類にも存在する。

| JaCoCo | Backend全体 | Auth Domain | Global Security | Google認証クラス |
| --- | ---: | ---: | ---: | ---: |
| Instruction | 97.41% | 99.36% | 99.18% | 99.39% |
| Branch | 93.38% | 98.81% | 92.86% | 99.09% |
| Line | 97.27% | 99.11% | 98.74% | 99.15% |
| Method | 99.16% | 99.44% | 100% | 98.61% |
| Class | 100% | 100% | 100% | 100% |

Google認証クラスの集計はAuthパッケージ内でGoogleから始まるProductionクラス（内部クラスを含む）18件。Line 349/352、Branch 218/220。JaCoCoはJavaコードの計測であり、Luaや実ブラウザーの動作を直接計測しない。

GoogleLoginIntegrationTest 15件、GoogleLoginDisabledIntegrationTest 2件。実RSA署名、実Spring Security、実MySQL・Redis、登録・再ログイン・重複・不正署名・期限切れ・Nonce・再利用・CSRF・セッション生存期間・Rotation・Logout・同一会員のFamily独立性を検証。Google JWK HTTP応答のみテスト用に置換し、実Googleアカウントや外部Google通信は検証していない。

```bash
cd backend
./gradlew test --tests '*Google*Test' --console=plain
./gradlew clean test jacocoTestReport spotlessCheck --console=plain
```

テスト結果：`backend/build/reports/tests/test/index.html`、JaCoCo：`backend/build/reports/jacoco/test/html/index.html`。上記数値はCommit 5時点のローカル記録であり、将来のmain統合時の件数やCI結果を保証しない。

## 13. 残課題

- Googleログイン画面・Frontend状態管理との統合はPR #167でmainへ反映済み。
- 2026-12-19に実Googleアカウントを使用したローカル統合検証を実施済み。詳細は[Frontend統合検証記録](../../frontend/docs/integration-verification.md)を参照する。実際の本番配備環境での検証は未実施。
- Googleアカウント手動連携（再認証、用途分離、既存会員の所有権確認）、連携解除等は別途設計する。
- テナント・店舗単位の認可は別ドメインの契約と統合する。
- HTTPS、Origin、Cookie、CSP、Proxy信頼境界、Redis障害監視・容量・運用、本番負荷に応じたRate Limitを確認する。
- CI成功・PR Mergeは別途確認する。高いカバレッジは完全な安全性を意味しない。

## 14. 関連ドキュメント

- [API設計](api-design.md)
- [DB設計](database-design.md)
- [Localログイン](local-login.md)
- [JWT認証](jwt-authentication.md)
- [Refresh API](refresh-api.md)
- [Logout API](logout-api.md)
- [Rate Limiting](rate-limiting.md)
- [README](../../README.md)

<!-- issue100-docs:v1 -->
