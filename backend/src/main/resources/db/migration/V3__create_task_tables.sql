CREATE TABLE tasks
(
    id           BIGINT       NOT NULL AUTO_INCREMENT,
    tenant_id    BIGINT       NOT NULL,
    created_by   BIGINT       NOT NULL,
    title        VARCHAR(200) NOT NULL,
    content      TEXT,
    due_at       DATETIME(6),
    status       VARCHAR(20)  NOT NULL DEFAULT 'DRAFT',
    published_at DATETIME(6),
    cancelled_at DATETIME(6),
    created_at   DATETIME(6) NOT NULL,
    updated_at   DATETIME(6) NOT NULL,
    version      BIGINT       NOT NULL DEFAULT 0,

    PRIMARY KEY (id),
    UNIQUE KEY uk_tasks_tenant_id_id (tenant_id, id),

    CONSTRAINT fk_tasks_tenant
        FOREIGN KEY (tenant_id)
            REFERENCES tenants (id),

    CONSTRAINT fk_tasks_created_by
        FOREIGN KEY (tenant_id, created_by)
            REFERENCES tenant_memberships (tenant_id, user_id)
            ON DELETE RESTRICT
            ON UPDATE RESTRICT,

    CONSTRAINT chk_tasks_status
        CHECK (status IN ('DRAFT', 'PUBLISHED', 'CANCELLED'))
) ENGINE = InnoDB
    DEFAULT CHARACTER SET = utf8mb4
    COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE task_assignments
(
    id                   BIGINT      NOT NULL AUTO_INCREMENT,
    tenant_id            BIGINT      NOT NULL,
    task_id              BIGINT      NOT NULL,
    branch_id            BIGINT      NOT NULL,
    tenant_membership_id BIGINT,
    assigned_by          BIGINT      NOT NULL,
    status VARCHAR(24)
        CHARACTER SET ascii COLLATE ascii_bin
        NOT NULL DEFAULT 'ASSIGNED',
    assigned_at          DATETIME(6) NOT NULL,
    created_at           DATETIME(6) NOT NULL,
    updated_at           DATETIME(6) NOT NULL,
    version              BIGINT      NOT NULL DEFAULT 0,

    PRIMARY KEY (id),
    UNIQUE KEY uk_task_assignments_task_branch (tenant_id, task_id, branch_id),
    UNIQUE KEY uk_task_assignments_tenant_id_id (tenant_id, id),

    CONSTRAINT fk_task_assignments_task
        FOREIGN KEY (tenant_id, task_id)
            REFERENCES tasks (tenant_id, id),

    CONSTRAINT fk_task_assignments_branch
        FOREIGN KEY (tenant_id, branch_id)
            REFERENCES branches (tenant_id, id),

    CONSTRAINT fk_task_assignments_membership
        FOREIGN KEY (tenant_id, branch_id, tenant_membership_id)
            REFERENCES branch_memberships (tenant_id, branch_id, tenant_membership_id),

    CONSTRAINT fk_task_assignments_assigned_by
        FOREIGN KEY (tenant_id, assigned_by)
            REFERENCES tenant_memberships (tenant_id, user_id),

    CONSTRAINT chk_task_assignments_status
        CHECK (status IN ('ASSIGNED', 'IN_REVIEW', 'APPROVED', 'REJECTED', 'CANCELLED'))
) ENGINE = InnoDB
    DEFAULT CHARACTER SET = utf8mb4
    COLLATE = utf8mb4_0900_ai_ci;
