-- # V2: 会社・店舗・所属・招待テーブルの作成

-- tenants
CREATE TABLE tenants
(
    id         BIGINT                                    NOT NULL AUTO_INCREMENT,
    name       VARCHAR(100)                              NOT NULL,
    status     VARCHAR(20)
                   CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT 'ACTIVE',
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,

    CONSTRAINT pk_tenants
        PRIMARY KEY (id),

    CONSTRAINT chk_tenants_status
        CHECK (status IN ('ACTIVE', 'INACTIVE'))

) ENGINE = InnoDB
  DEFAULT CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci;

-- branches
CREATE TABLE branches
(
    id         BIGINT                                    NOT NULL AUTO_INCREMENT,
    tenant_id  BIGINT                                    NOT NULL,
    name       VARCHAR(100)                              NOT NULL,
    address    VARCHAR(255),
    status     VARCHAR(20)
                   CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT 'ACTIVE',
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,

    CONSTRAINT pk_branches
        PRIMARY KEY (id),

    CONSTRAINT fk_branches_tenant
        FOREIGN KEY (tenant_id)
            REFERENCES tenants (id)
            ON DELETE RESTRICT
            ON UPDATE RESTRICT,

    CONSTRAINT uk_branches_tenant_id
        UNIQUE (tenant_id, id),

    CONSTRAINT uk_branches_tenant_name
        UNIQUE (tenant_id, name),

    CONSTRAINT chk_branches_status
        CHECK (status IN ('ACTIVE', 'INACTIVE')),

    KEY        idx_branches_tenant_status_id (tenant_id, status, id)
) ENGINE = InnoDB
  DEFAULT CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci;

-- tenant_memberships: tenant所属 user 情報管理
CREATE TABLE tenant_memberships
(
    id         BIGINT                                    NOT NULL AUTO_INCREMENT,
    tenant_id  BIGINT                                    NOT NULL,
    user_id    BIGINT                                    NOT NULL,
    role       VARCHAR(20)
                   CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    status     VARCHAR(20)
                   CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT 'ACTIVE',
    joined_at  DATETIME(6) NOT NULL,
    ended_at   DATETIME(6),
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,

    CONSTRAINT pk_tenant_memberships
        PRIMARY KEY (id),

    CONSTRAINT fk_tenant_memberships_tenant
        FOREIGN KEY (tenant_id)
            REFERENCES tenants (id)
            ON DELETE RESTRICT
            ON UPDATE RESTRICT,

    CONSTRAINT fk_tenant_memberships_user
        FOREIGN KEY (user_id)
            REFERENCES users (id)
            ON DELETE RESTRICT
            ON UPDATE RESTRICT,

    CONSTRAINT uk_tenant_memberships_tenant_user
        UNIQUE (tenant_id, user_id),

    CONSTRAINT uk_tenant_memberships_tenant_id
        UNIQUE (tenant_id, id),

    CONSTRAINT chk_tenant_memberships_role
        CHECK (role IN ('HQ_ADMIN', 'MEMBER')), -- HQ_ADMIN: 本社の管理者、MEMBER: 以外のuser

    CONSTRAINT chk_tenant_memberships_status_ended_at
        CHECK (
            (status = 'ACTIVE' AND ended_at IS NULL)
                OR (status = 'INACTIVE' AND ended_at IS NOT NULL)
            ),

    KEY        idx_tenant_memberships_user_status_tenant (user_id, status, tenant_id),
    KEY        idx_tenant_memberships_tenant_status_role (tenant_id, status, ROLE)
) ENGINE = InnoDB
  DEFAULT CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci;

-- branch_memberships
CREATE TABLE branch_memberships
(
    id                   BIGINT                                    NOT NULL AUTO_INCREMENT,
    tenant_id            BIGINT                                    NOT NULL,
    branch_id            BIGINT                                    NOT NULL,
    tenant_membership_id BIGINT                                    NOT NULL,
    role                 VARCHAR(20)
                             CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    status               VARCHAR(20)
                             CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT 'ACTIVE',
    assigned_at          DATETIME(6) NOT NULL,
    unassigned_at        DATETIME(6) NULL,
    created_at           DATETIME(6) NOT NULL,
    updated_at           DATETIME(6) NOT NULL,

    CONSTRAINT pk_branch_memberships
        PRIMARY KEY (id),

    CONSTRAINT fk_branch_memberships_branch
        FOREIGN KEY (tenant_id, branch_id)
            REFERENCES branches (tenant_id, id)
            ON DELETE RESTRICT
            ON UPDATE RESTRICT,

    CONSTRAINT fk_branch_memberships_membership
        FOREIGN KEY (tenant_id, tenant_membership_id)
            REFERENCES tenant_memberships (tenant_id, id)
            ON DELETE RESTRICT
            ON UPDATE RESTRICT,

    CONSTRAINT uk_branch_memberships_tenant_branch_membership
        UNIQUE (tenant_id, branch_id, tenant_membership_id),

    CONSTRAINT chk_branch_memberships_role
        CHECK (role IN ('MANAGER', 'STAFF')),

    CONSTRAINT chk_branch_memberships_status_unassigned_at
        CHECK (
            (status = 'ACTIVE' AND unassigned_at IS NULL)
                OR (status = 'INACTIVE' AND unassigned_at IS NOT NULL)
            ),

    KEY                  idx_branch_memberships_tenant_membership_status (tenant_id, tenant_membership_id, status)

) ENGINE = InnoDB
  DEFAULT CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE invitations
(
    id          BIGINT                                           NOT NULL AUTO_INCREMENT,
    tenant_id   BIGINT                                           NOT NULL,
    branch_id   BIGINT NULL,
    email       VARCHAR(254)
                    CHARACTER SET ascii COLLATE ascii_general_ci NOT NULL,
    tenant_role VARCHAR(20)
                    CHARACTER SET ascii COLLATE ascii_bin        NOT NULL,
    branch_role VARCHAR(20)
                    CHARACTER SET ascii COLLATE ascii_bin NULL,
    token_hash  CHAR(64)
                    CHARACTER SET ascii COLLATE ascii_bin        NOT NULL,
    invited_by  BIGINT                                           NOT NULL,
    status      VARCHAR(20)
                    CHARACTER SET ascii COLLATE ascii_bin        NOT NULL DEFAULT 'PENDING', -- PENDING 대기, ACCEPTED 수락, REVOKED 취소
    expires_at  DATETIME(6) NOT NULL,                                                        -- 초대 만료 시각
    accepted_by BIGINT NULL,
    accepted_at DATETIME(6) NULL,
    created_at  DATETIME(6) NOT NULL,
    updated_at  DATETIME(6) NOT NULL,

    CONSTRAINT pk_invitations
        PRIMARY KEY (id),

    CONSTRAINT uk_invitations_token_hash
        UNIQUE (token_hash),

    CONSTRAINT fk_invitations_tenant
        FOREIGN KEY (tenant_id)
            REFERENCES tenants (id)
            ON DELETE RESTRICT
            ON UPDATE RESTRICT,

    CONSTRAINT fk_invitations_branch
        FOREIGN KEY (tenant_id, branch_id)
            REFERENCES branches (tenant_id, id)
            ON DELETE RESTRICT
            ON UPDATE RESTRICT,

    CONSTRAINT fk_invitations_inviter
        FOREIGN KEY (tenant_id, invited_by)
            REFERENCES tenant_memberships (tenant_id, user_id)
            ON DELETE RESTRICT
            ON UPDATE RESTRICT,

    CONSTRAINT fk_invitations_acceptor
        FOREIGN KEY (tenant_id, accepted_by)
            REFERENCES tenant_memberships (tenant_id, user_id)
            ON DELETE RESTRICT
            ON UPDATE RESTRICT,

    CONSTRAINT chk_invitations_role_branch
        CHECK (
            (tenant_role = 'HQ_ADMIN' AND branch_id IS NULL AND branch_role IS NULL)
                OR (
                tenant_role = 'MEMBER' AND branch_id IS NOT NULL
                    AND branch_role IS NOT NULL AND branch_role IN ('MANAGER', 'STAFF')
                )
            ),

    CONSTRAINT chk_invitations_status_accepted
        CHECK (
            (status = 'ACCEPTED' AND accepted_by IS NOT NULL AND accepted_at IS NOT NULL)
                OR (status IN ('PENDING', 'REVOKED') AND accepted_by IS NULL AND accepted_at IS NULL)
            ),

    CONSTRAINT chk_invitations_expires_at
        CHECK (expires_at > created_at),

    KEY         idx_invitations_tenant_email_status_expires (tenant_id, email, status, expires_at)
) ENGINE = InnoDB
  DEFAULT CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci;
