-- # V6: コミュニティ(掲示板・投稿・コメント)テーブルの作成

-- --------------------------------------------------
-- 1. boards
-- 会社全体または店舗ごとの掲示板
-- --------------------------------------------------
CREATE TABLE boards
(
    id         BIGINT       NOT NULL AUTO_INCREMENT,
    tenant_id  BIGINT       NOT NULL,
    branch_id  BIGINT       NULL,
    scope      VARCHAR(20)
                   CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    name       VARCHAR(100) NOT NULL,
    -- 会社全体の掲示板は branch_id が NULL のため、0 に置き換えて重複を防ぐ
    branch_key BIGINT AS (COALESCE(branch_id, 0)) STORED NOT NULL,
    created_at DATETIME(6)  NOT NULL,
    updated_at DATETIME(6)  NOT NULL,

    CONSTRAINT pk_boards
        PRIMARY KEY (id),

    CONSTRAINT fk_boards_tenant
        FOREIGN KEY (tenant_id)
            REFERENCES tenants (id),

    CONSTRAINT fk_boards_branch
        FOREIGN KEY (tenant_id, branch_id)
            REFERENCES branches (tenant_id, id),

    CONSTRAINT uk_boards_tenant_id
        UNIQUE (tenant_id, id),

    CONSTRAINT uk_boards_tenant_branch
        UNIQUE (tenant_id, branch_key),

    CONSTRAINT chk_boards_scope_branch
        CHECK (
            (scope = 'TENANT' AND branch_id IS NULL)
                OR (scope = 'BRANCH' AND branch_id IS NOT NULL)
            ),

    INDEX idx_boards_tenant_scope (tenant_id, scope)

) ENGINE = InnoDB
  DEFAULT CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci;

-- --------------------------------------------------
-- 2. posts
-- 掲示板の投稿(原文のみ保存。翻訳は保存しない)
-- --------------------------------------------------
CREATE TABLE posts
(
    id         BIGINT       NOT NULL AUTO_INCREMENT,
    tenant_id  BIGINT       NOT NULL,
    board_id   BIGINT       NOT NULL,
    author_id  BIGINT       NOT NULL,
    title      VARCHAR(200) NOT NULL,
    content    TEXT         NOT NULL,
    deleted_at DATETIME(6)  NULL,
    created_at DATETIME(6)  NOT NULL,
    updated_at DATETIME(6)  NOT NULL,
    version    BIGINT       NOT NULL DEFAULT 0,

    CONSTRAINT pk_posts
        PRIMARY KEY (id),

    CONSTRAINT fk_posts_board
        FOREIGN KEY (tenant_id, board_id)
            REFERENCES boards (tenant_id, id),

    CONSTRAINT fk_posts_author
        FOREIGN KEY (tenant_id, author_id)
            REFERENCES tenant_memberships (tenant_id, user_id),

    CONSTRAINT uk_posts_tenant_id
        UNIQUE (tenant_id, id),

    INDEX idx_posts_board_list (tenant_id, board_id, deleted_at, created_at, id)

) ENGINE = InnoDB
  DEFAULT CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci;

-- --------------------------------------------------
-- 3. comments
-- 投稿へのコメント(原文のみ保存)
-- --------------------------------------------------
CREATE TABLE comments
(
    id         BIGINT      NOT NULL AUTO_INCREMENT,
    tenant_id  BIGINT      NOT NULL,
    post_id    BIGINT      NOT NULL,
    author_id  BIGINT      NOT NULL,
    content    TEXT        NOT NULL,
    deleted_at DATETIME(6) NULL,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    version    BIGINT      NOT NULL DEFAULT 0,

    CONSTRAINT pk_comments
        PRIMARY KEY (id),

    CONSTRAINT fk_comments_post
        FOREIGN KEY (tenant_id, post_id)
            REFERENCES posts (tenant_id, id),

    CONSTRAINT fk_comments_author
        FOREIGN KEY (tenant_id, author_id)
            REFERENCES tenant_memberships (tenant_id, user_id),

    INDEX idx_comments_post_list (tenant_id, post_id, deleted_at, created_at, id)

) ENGINE = InnoDB
  DEFAULT CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci;
