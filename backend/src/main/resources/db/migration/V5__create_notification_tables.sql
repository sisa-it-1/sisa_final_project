-- TASK-009 / notifications
CREATE TABLE notifications (
    id BIGINT NOT NULL AUTO_INCREMENT,
    tenant_id BIGINT NOT NULL,
    recipient_user_id BIGINT NOT NULL,
    assignment_id BIGINT NOT NULL,
    report_id BIGINT NULL,
    event_type VARCHAR(30)
        CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    event_key VARCHAR(150)
        CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    message VARCHAR(500) NOT NULL,
    read_at DATETIME(6) NULL,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,

    PRIMARY KEY (id),

    CONSTRAINT uq_notifications_recipient_event
        UNIQUE (tenant_id, recipient_user_id, event_key),

    CONSTRAINT fk_notifications_recipient
        FOREIGN KEY (tenant_id, recipient_user_id)
        REFERENCES tenant_memberships (tenant_id, user_id),

    CONSTRAINT fk_notifications_assignment
        FOREIGN KEY (tenant_id, assignment_id)
        REFERENCES task_assignments (tenant_id, id),

    CONSTRAINT fk_notifications_report
        FOREIGN KEY (tenant_id, assignment_id, report_id)
        REFERENCES reports (tenant_id, assignment_id, id),

    CONSTRAINT chk_notifications_event_type
        CHECK (event_type IN (
            'TASK_ASSIGNED',
            'REPORT_SUBMITTED',
            'REPORT_APPROVED',
            'REPORT_REJECTED'
        )),

    CONSTRAINT chk_notifications_report_required
        CHECK (
            (event_type = 'TASK_ASSIGNED' AND report_id IS NULL)
            OR
            (event_type <> 'TASK_ASSIGNED' AND report_id IS NOT NULL)
        ),

    INDEX idx_notifications_recipient_read_created
        (tenant_id, recipient_user_id, read_at, created_at, id)

) ENGINE=InnoDB
  DEFAULT CHARSET=utf8mb4
  COLLATE=utf8mb4_0900_ai_ci;