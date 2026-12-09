-- # V1: 会員・認証関連テーブルの作成

-- --------------------------------------------------
-- 1. users
-- 会員の共通情報
-- --------------------------------------------------

CREATE TABLE users (
    id BIGINT NOT NULL AUTO_INCREMENT,
    email VARCHAR(254)
        CHARACTER SET ascii COLLATE ascii_general_ci NOT NULL,
    display_name VARCHAR(100) NOT NULL,
    status VARCHAR(20)
        CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT 'PENDING',
    email_verified_at DATETIME(6) NULL,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,

    CONSTRAINT pk_users
        PRIMARY KEY (id),

    CONSTRAINT uk_users_email
        UNIQUE (email),

    CONSTRAINT chk_users_status
        CHECK (status IN ('PENDING', 'ACTIVE', 'SUSPENDED')),

    CONSTRAINT chk_users_active_email_verified
        CHECK (
            status <> 'ACTIVE'
            OR email_verified_at IS NOT NULL
        )

) ENGINE = InnoDB
  DEFAULT CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci;


-- --------------------------------------------------
-- 2. local_credentials
-- メールアドレス・パスワード認証情報
-- --------------------------------------------------

CREATE TABLE local_credentials (
    user_id BIGINT NOT NULL,
    password_hash VARCHAR(255)
        CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,

    CONSTRAINT pk_local_credentials
        PRIMARY KEY (user_id),

    CONSTRAINT fk_local_credentials_user
        FOREIGN KEY (user_id)
        REFERENCES users (id)
        ON DELETE RESTRICT
        ON UPDATE RESTRICT

) ENGINE = InnoDB
  DEFAULT CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci;


-- --------------------------------------------------
-- 3. oauth_accounts
-- 外部認証サービスとのアカウント連携情報
-- --------------------------------------------------

CREATE TABLE oauth_accounts (
    id BIGINT NOT NULL AUTO_INCREMENT,
    user_id BIGINT NOT NULL,
    provider VARCHAR(30)
        CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    provider_subject VARCHAR(255)
        CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,

    CONSTRAINT pk_oauth_accounts
        PRIMARY KEY (id),

    CONSTRAINT fk_oauth_accounts_user
        FOREIGN KEY (user_id)
        REFERENCES users (id)
        ON DELETE RESTRICT
        ON UPDATE RESTRICT,

    CONSTRAINT uk_oauth_accounts_provider_subject
        UNIQUE (provider, provider_subject),

    CONSTRAINT uk_oauth_accounts_user_provider
        UNIQUE (user_id, provider),

    CONSTRAINT chk_oauth_accounts_provider
        CHECK (provider IN ('GOOGLE'))

) ENGINE = InnoDB
  DEFAULT CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci;
