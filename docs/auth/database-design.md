# 会員・認証データベース設計書

| 項目             | 内容                                                                                                                           |
| ---------------- | ------------------------------------------------------------------------------------------------------------------------------ |
| プロジェクト     | Tsunagu-Work（つなぐワーク）                                                                                                   |
| 対象             | 会員・認証の永続化基盤                                                                                                         |
| 更新日           | 2026-12-09                                                                                                                     |
| 関連Issue        | [#26](https://github.com/sisa-it-1/sisa_final_project/issues/26)                                                               |
| 関連PR           | [#27](https://github.com/sisa-it-1/sisa_final_project/pull/27)、[#32](https://github.com/sisa-it-1/sisa_final_project/pull/32) |
| マイグレーション | `V1__create_user_tables.sql`                                                                                                   |

## 1. 目的と対象範囲

会員の共通情報と認証方式固有の情報を分離し、メールアドレス・パスワード認証およびGoogle OAuth2 / OIDC認証に対応可能なデータ構造を提供する。会員は認証方式に依存しない共通の `users.id` で識別する。

本書はV1の実装済みスキーマ、JPAマッピングおよび永続化テストを記述する。V1の範囲外となる会員登録・メール送信・メール認証・Localログイン・JWT/Redis Token内部基盤は後続Issueで実装済みである。Google ID Tokenによる登録・ログインはIssue #100で実装済み。手動アカウント連携および所属管理は別途扱う。

## 2. 基本設計方針

- MySQL 8.4 LTS / InnoDBを使用する。
- テーブル名およびカラム名はsnake_caseとする。
- IDは符号付きBIGINT、JavaではLongを使用する。
- テーブル既定の文字セットはutf8mb4、照合順序はutf8mb4_0900_ai_ciとする。
- メールアドレスはASCII、比較は大文字・小文字を区別しないascii_general_ciとする。
- 状態、認証プロバイダー、プロバイダー固有ID、パスワードハッシュはASCII / ascii_binとする。
- 日時はDATETIME(6)で保存し、アプリケーションではUTCのLocalDateTimeとして取り扱う。DATETIME自体にはタイムゾーン情報がないため、書き込み側でUTCを統一する。
- スキーマはFlywayで管理し、Hibernateのddl-autoはvalidateとする。
- 会員情報は組織に依存しない共通情報とし、組織・店舗への所属および権限は後続の所属テーブルで管理する。

## 3. ER図

```mermaid
erDiagram
    users ||--o| local_credentials : "local authentication"
    users ||--o{ oauth_accounts : "external authentication"
    users {
        BIGINT id PK
        VARCHAR email UK
        VARCHAR display_name
        VARCHAR status
        DATETIME email_verified_at
        DATETIME created_at
        DATETIME updated_at
    }
    local_credentials {
        BIGINT user_id PK, FK
        VARCHAR password_hash
        DATETIME created_at
        DATETIME updated_at
    }
    oauth_accounts {
        BIGINT id PK
        BIGINT user_id FK
        VARCHAR provider
        VARCHAR provider_subject
        DATETIME created_at
        DATETIME updated_at
    }
```

- users : local_credentials = 1 : 0..1。認証情報の主キーと会員の主キーを共有する。
- users : oauth_accounts = 1 : 0..N。ただし会員ごとに同一providerは1件までであり、V1で許可するproviderはGOOGLEのみのため、現時点で実際に登録できる外部認証情報は会員ごとに最大1件である。
- 外部認証情報はproviderとprovider_subjectの組み合わせで識別する。

## 4. テーブル定義

### 4.1 users

会員共通情報を管理する。パスワードおよび外部認証情報は保持しない。

| カラム            | 型           | NULL | デフォルト・制約    | 説明                     |
| ----------------- | ------------ | ---- | ------------------- | ------------------------ |
| id                | BIGINT       | NO   | PK / AUTO_INCREMENT | 会員ID                   |
| email             | VARCHAR(254) | NO   | UNIQUE              | 正規化済みメールアドレス |
| display_name      | VARCHAR(100) | NO   | —                   | 表示名                   |
| status            | VARCHAR(20)  | NO   | PENDING / CHECK     | 会員状態                 |
| email_verified_at | DATETIME(6)  | YES  | NULL                | メール認証日時（UTC）    |
| created_at        | DATETIME(6)  | NO   | —                   | 作成日時（UTC）          |
| updated_at        | DATETIME(6)  | NO   | —                   | 更新日時（UTC）          |

| 制約名                          | 定義                                                |
| ------------------------------- | --------------------------------------------------- |
| pk_users                        | PRIMARY KEY (id)                                    |
| uk_users_email                  | UNIQUE (email)                                      |
| chk_users_status                | status IN ('PENDING', 'ACTIVE', 'SUSPENDED')        |
| chk_users_active_email_verified | status <> 'ACTIVE' OR email_verified_at IS NOT NULL |

### 4.2 local_credentials

メールアドレス・パスワード認証に必要なハッシュ値を管理する。メールアドレスはusersから取得する。

| カラム        | 型           | NULL | デフォルト・制約 | 説明                              |
| ------------- | ------------ | ---- | ---------------- | --------------------------------- |
| user_id       | BIGINT       | NO   | PK / FK          | users.idと同一のID                |
| password_hash | VARCHAR(255) | NO   | —                | PasswordEncoderで生成したハッシュ |
| created_at    | DATETIME(6)  | NO   | —                | 作成日時（UTC）                   |
| updated_at    | DATETIME(6)  | NO   | —                | 更新日時（UTC）                   |

| 制約名                    | 定義                                                                             |
| ------------------------- | -------------------------------------------------------------------------------- |
| pk_local_credentials      | PRIMARY KEY (user_id)                                                            |
| fk_local_credentials_user | FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE RESTRICT ON UPDATE RESTRICT |

パスワードの平文は保存しない。現在のDelegatingPasswordEncoderではBCryptが使用され、ハッシュに方式を識別するプレフィックス（例：`{bcrypt}`）が付与される。ハッシュ値もAPIレスポンスやログには出力しない。

### 4.3 oauth_accounts

外部認証サービスと会員の連携情報を管理する。Googleのメールアドレスではなく、検証済みID Tokenのsubject（sub）を外部アカウントの識別子として使用する方針とする。

| カラム           | 型           | NULL | デフォルト・制約    | 説明                         |
| ---------------- | ------------ | ---- | ------------------- | ---------------------------- |
| id               | BIGINT       | NO   | PK / AUTO_INCREMENT | 外部認証情報ID               |
| user_id          | BIGINT       | NO   | FK                  | 連携先会員ID                 |
| provider         | VARCHAR(30)  | NO   | CHECK               | 認証サービス（V1ではGOOGLE） |
| provider_subject | VARCHAR(255) | NO   | —                   | 外部サービス固有の識別子     |
| created_at       | DATETIME(6)  | NO   | —                   | 作成日時（UTC）              |
| updated_at       | DATETIME(6)  | NO   | —                   | 更新日時（UTC）              |

| 制約名                             | 定義                                                                             |
| ---------------------------------- | -------------------------------------------------------------------------------- |
| pk_oauth_accounts                  | PRIMARY KEY (id)                                                                 |
| fk_oauth_accounts_user             | FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE RESTRICT ON UPDATE RESTRICT |
| uk_oauth_accounts_provider_subject | UNIQUE (provider, provider_subject)                                              |
| uk_oauth_accounts_user_provider    | UNIQUE (user_id, provider)                                                       |
| chk_oauth_accounts_provider        | provider IN ('GOOGLE')                                                           |

同一Googleアカウントを複数の会員に紐づけること、および同一会員に複数のGoogleアカウントを紐づけることを禁止する。Googleのアクセストークンやリフレッシュトークンは本テーブルには保存しない。

## 5. インデックスと参照整合性

| テーブル          | キー                                                            | 主な用途                         |
| ----------------- | --------------------------------------------------------------- | -------------------------------- |
| users             | PRIMARY (id)                                                    | 会員IDによる検索                 |
| users             | uk_users_email (email)                                          | メール検索・重複防止             |
| local_credentials | PRIMARY (user_id)                                               | 会員IDによる認証情報検索         |
| oauth_accounts    | PRIMARY (id)                                                    | 外部認証情報IDによる検索         |
| oauth_accounts    | uk_oauth_accounts_provider_subject (provider, provider_subject) | 外部アカウント検索・重複防止     |
| oauth_accounts    | uk_oauth_accounts_user_provider (user_id, provider)             | 会員ごとの認証方式検索・重複防止 |

外部キーの削除・更新動作はRESTRICTとする。会員を削除する際に関連認証情報を暗黙に削除しない。会員削除・退会の業務仕様は別途定義する。

## 6. 会員状態

| 状態      | 意味           | ログイン方針             |
| --------- | -------------- | ------------------------ |
| PENDING   | メール認証待ち | 不可                     |
| ACTIVE    | 利用可能       | 認証方式の検証成功時に可 |
| SUSPENDED | 利用停止       | 不可                     |

```mermaid
stateDiagram-v2
    [*] --> PENDING : メール会員登録（予定）
    PENDING --> ACTIVE : メール認証成功（予定）
    [*] --> ACTIVE : Googleによる認証済み会員作成（#100）
    ACTIVE --> SUSPENDED : 利用停止（将来）
```

現時点のUser EntityではcreatePending、createVerified、verifyEmail、isActiveを実装している。verifyEmailはPENDINGの会員のみ実行可能とする。SUSPENDEDへの変更および復帰の処理は未実装である。

DBのCHECK制約は状態値の集合およびACTIVE時の認証日時の必須性を保証する。すべての状態遷移やログイン可否をDBが保証するわけではなく、業務ロジックで制御する。

## 7. メールアドレスと認証方式の運用方針

### 7.1 メールアドレスの正規化（実装済み）

User.normalizeEmail()で前後の空白をstrip()により除去し、Locale.ROOTで小文字に変換する。users.emailのUNIQUE制約でも大文字・小文字を区別しない重複を防止する。ASCIIのメールアドレスを対象とし、入力形式・長さ等の検証は後続のAPIで実施する。検索前にも同一の正規化を行う。

### 7.2 認証方式ごとのレコード構成（後続実装方針）

| 会員種別                 | users | local_credentials | oauth_accounts |
| ------------------------ | ----- | ----------------- | -------------- |
| メール登録のみ           | 1件   | 1件               | なし           |
| Google登録のみ           | 1件   | なし              | 1件            |
| メール登録後にGoogle連携 | 1件   | 1件               | 1件            |

- メール登録済み会員のGoogleアカウント連携は、本人確認を伴う明示的な操作として後続Issueで実装する。
- 同じメールアドレスを持つGoogleアカウントを既存会員へ自動的に統合しない。
- Google登録のみの会員はメールアドレス・パスワード方式でログインできない。パスワード追加はMVPの対象外とする。
- 両方の方式を連携した場合は同じusers.idで認証する。
- これらの業務ルール、ID Tokenの検証、本人確認および連携の認可は後続Serviceで実装・検証する。V1の制約だけでは保証されない。

### 7.3 一時的な認証データ（実装状況）

メール認証コードは6桁、有効期限5分、誤入力上限5回とし、Redisで管理する。Access TokenはJWT、Refresh TokenはRedisで管理する。Issue #67でv2 Family管理・Rotation・Reuse Detection・Family単位の失効を内部実装済み。MySQLのスキーマ変更はない。公開更新APIはIssue #85で実装済み。MySQLスキーマの追加変更はない。詳細は [Refresh Token v2設計・実装ガイド](refresh-token-rotation.md) を参照する。

## 8. JPAマッピング

| クラス            | 対応・役割                                                  |
| ----------------- | ----------------------------------------------------------- |
| User              | users / GenerationType.IDENTITY / 会員生成・認証状態変更    |
| UserStatus        | PENDING、ACTIVE、SUSPENDED                                  |
| LocalCredential   | local_credentials / @OneToOne(LAZY) + @MapsId               |
| OAuthAccount      | oauth_accounts / GenerationType.IDENTITY / @ManyToOne(LAZY) |
| OAuthProvider     | GOOGLE                                                      |
| BaseTimeEntity    | @MappedSuperclass / @CreatedDate / @LastModifiedDate        |
| JpaAuditingConfig | JPA Auditing有効化、UTC・マイクロ秒精度の日時供給           |

状態とproviderのEnumはEnumType.STRINGと@JdbcTypeCode(SqlTypes.VARCHAR)を使用し、V1のVARCHAR定義と対応させる。各Entityはprotectedの引数なしコンストラクタを備え、生成用ファクトリメソッドを使用する。任意の全項目Setterは提供しない。

## 9. Repository

| Repository                | メソッド（JpaRepositoryの共通メソッドを除く）         | 用途                                           |
| ------------------------- | ----------------------------------------------------- | ---------------------------------------------- |
| UserRepository            | findByEmail(String)                                   | メールアドレスによる会員検索                   |
| UserRepository            | existsByEmail(String)                                 | メールアドレスの存在確認                       |
| LocalCredentialRepository | なし                                                  | findById(userId)等の共通メソッドで認証情報検索 |
| OAuthAccountRepository    | findByProviderAndProviderSubject(provider, subject)   | 外部アカウント検索                             |
| OAuthAccountRepository    | existsByProviderAndProviderSubject(provider, subject) | 外部アカウントの存在確認                       |
| OAuthAccountRepository    | existsByUser_IdAndProvider(userId, provider)          | 会員の認証方式連携有無確認                     |

存在確認だけでは並行登録時の重複を防げないため、最終的な一意性はDBのUNIQUE制約で保証する。会員登録時のusersおよびlocal_credentialsの作成は同一DBトランザクションで実施する方針とし、競合時の例外変換は後続APIで定義する。

## 10. Flywayとスキーマ管理

配置先：`backend/src/main/resources/db/migration/V1__create_user_tables.sql`

適用順序はusers → local_credentials → oauth_accountsとする。起動時にFlywayがマイグレーションを適用し、HibernateがJPAマッピングとの整合性を検証する（ddl-auto: validate）。適用済みV1は原則変更せず、変更時はチームで採番を調整し、新しいマイグレーションを作成する。

他ドメインはusers.idを会員の共通識別子として使用する。組織・店舗の所属およびテナント境界は後続スキーマで定義し、usersに直接所属情報を追加しない方針とする。

## 11. 永続化テスト

TestcontainersのMySQLおよびRedis専用環境、Spring Profile test、Flyway、@SpringBootTest、@Transactionalを使用する。テスト終了時にDBトランザクションをロールバックする。保存後は必要に応じてflushとEntityManager.clearを行い、実DBからの再取得を検証する。

### 11.1 UserRepositoryTest（7件）

| メソッド                             | 検証内容                                     |
| ------------------------------------ | -------------------------------------------- |
| savesAndFindsPendingUser             | PENDING会員の保存・再取得                    |
| normalizesEmail                      | メール正規化および検索                       |
| verifiesEmail                        | PENDINGからACTIVEへの変更と認証日時          |
| createsVerifiedUser                  | 認証済み会員の保存                           |
| rejectsDuplicateEmail                | 正規化後のメール重複拒否                     |
| rejectsActiveUserWithoutVerification | CHECK制約違反（MySQL 3819 / HY000 / 制約名） |
| setsAuditTimestamps                  | 作成日時・更新日時の自動設定                 |

### 11.2 LocalCredentialRepositoryTest（3件）

| メソッド                        | 検証内容                              |
| ------------------------------- | ------------------------------------- |
| savesAndFindsLocalCredential    | @MapsId、ハッシュ保存・取得および照合 |
| rejectsCredentialWithoutUser    | 存在しない会員へのFK違反              |
| rejectsDuplicateLocalCredential | 同一会員のPK重複拒否                  |

### 11.3 OAuthAccountRepositoryTest（4件）

| メソッド                        | 検証内容                           |
| ------------------------------- | ---------------------------------- |
| savesAndFindsGoogleAccount      | 外部認証情報の保存・検索・存在確認 |
| rejectsDuplicateProviderSubject | providerとsubjectの重複拒否        |
| rejectsDuplicateUserProvider    | user_idとproviderの重複拒否        |
| rejectsOAuthAccountWithoutUser  | 存在しない会員へのFK違反           |

実行方法（Docker起動済みの状態でプロジェクトルートから実行）：

```bash
cd backend
./gradlew test --tests "com.sisa.domain.user.repository.UserRepositoryTest" --tests "com.sisa.domain.auth.repository.*"
./gradlew clean build
```

PR #32においてBackend CIおよびFrontend CIの成功を確認済み（2026-12-09）。本テストは永続化基盤を対象とし、実際のメール配信、Google認証、JWT発行、アクセス制御の業務仕様等は後続テストの対象とする。V1のすべての制約パターンを網羅するものではない。

## 12. 実装状況と今後の課題

| 項目                              | 状態                    |
| --------------------------------- | ----------------------- |
| V1マイグレーション・3テーブル     | 実装済み                |
| Entity・Repository・JPA Auditing  | 実装済み                |
| 永続化テスト14件                  | 実装済み・PR #32 CI成功 |
| メール会員登録API | #34で実装済み |
| メール送信・Redis認証コード・再送 | #37・#39・#43・#48・#52で実装済み |
| Localログイン・JWT・Refresh Token | #56・#60・#62・#64・#67・#85で実装済み |
| Google ID Tokenによる登録・ログイン | #100で実装済み |
| Googleアカウント手動連携 | 未実装 |
| 組織・店舗所属との連携            | 後続ドメインで実装      |

## 13. 関連ソース

- [V1マイグレーション](../../backend/src/main/resources/db/migration/V1__create_user_tables.sql)
- [Userドメイン](../../backend/src/main/java/com/sisa/domain/user/)
- [Authドメイン](../../backend/src/main/java/com/sisa/domain/auth/)
- [JPA Auditing設定](../../backend/src/main/java/com/sisa/global/config/JpaAuditingConfig.java)
- [User永続化テスト](../../backend/src/test/java/com/sisa/domain/user/repository/UserRepositoryTest.java)
- [LocalCredential永続化テスト](../../backend/src/test/java/com/sisa/domain/auth/repository/LocalCredentialRepositoryTest.java)
- [OAuthAccount永続化テスト](../../backend/src/test/java/com/sisa/domain/auth/repository/OAuthAccountRepositoryTest.java)
- [プロジェクトREADME](../../README.md)

Issue #62のLocalログインおよび試行制限の現行仕様：[Localログイン設計・実装ガイド](local-login.md)。本書の過去Issueのテスト結果・実装範囲は当時の記録として保持する。

<!-- issue64-docs:v1 -->

<!-- issue67-docs:v1 -->

現在の公開更新APIの仕様・検証結果は [Refresh Token更新API設計・実装ガイド](refresh-api.md) を参照する。

<!-- issue85-docs:v1 -->

## Issue #100：Google登録・ログインの永続化

既存V1スキーマを使用し、新規Migrationは追加しない。新規Subjectでは正規化メールの重複を拒否し、同一DBトランザクションで `users`（ACTIVE、email_verified_at設定済み）と `oauth_accounts`（GOOGLE、検証済みsub）を作成する。`local_credentials` は作成しない。既存SubjectではDB上の会員状態を確認し、Googleから取得したメール・表示名で既存会員情報を自動更新しない。メールの重複またはSubjectの一意制約競合時はトランザクションをロールバックする。Challenge消費とセッション発行はDBトランザクションの外で行う。

詳細：[Google認証設計・実装ガイド](google-authentication.md)。

<!-- issue100-docs:v1 -->
