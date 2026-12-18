-- R02 / Issue #31
-- 업무 보고서 및 첨부파일 테이블 생성
-- 선행 조건: V2 조직 테이블, V3 업무 배정 테이블

-- ==================================================
-- 1. 업무 보고 테이블 (reports)
-- ==================================================

CREATE TABLE reports (

    -- 보고서 고유 ID (자동 증가)
                         id BIGINT NOT NULL AUTO_INCREMENT,

    -- 보고서가 소속된 회사 ID
                         tenant_id BIGINT NOT NULL,

    -- 보고 대상 업무 배정 ID
                         assignment_id BIGINT NOT NULL,

    -- 제출 회차 (최초 1, 재제출 시 증가)
                         revision_no INT NOT NULL,

    -- 보고서를 제출한 사용자 ID
                         submitted_by BIGINT NOT NULL,

    -- 업무 수행 결과 및 메모
                         memo TEXT NOT NULL,

    -- 보고서 상태
    -- SUBMITTED: 검토 대기
    -- APPROVED: 승인
    -- REJECTED: 반려
                         status VARCHAR(20)
                                CHARACTER SET ascii COLLATE ascii_bin
                             NOT NULL DEFAULT 'SUBMITTED',

    -- 보고서 제출 시각
                         submitted_at DATETIME(6) NOT NULL,

    -- 승인 또는 반려를 처리한 사용자 ID
                         reviewed_by BIGINT NULL,

    -- 승인 또는 반려 처리 시각
                         reviewed_at DATETIME(6) NULL,

    -- 반려 사유 (최대 1000자)
                         rejection_reason VARCHAR(1000) NULL,

    -- 데이터 생성 및 수정 시각 (UTC)
                         created_at DATETIME(6) NOT NULL,
                         updated_at DATETIME(6) NOT NULL,

    -- 동시 수정 충돌 방지를 위한 버전
                         version BIGINT NOT NULL DEFAULT 0,

    -- 기본 키
                         PRIMARY KEY (id),

    -- 동일 회사 및 배정에서 제출 회차 중복 방지
                         CONSTRAINT uq_reports_revision
                             UNIQUE (tenant_id, assignment_id, revision_no),

    -- 첨부파일 테이블의 복합 외래 키 참조용
                         CONSTRAINT uq_reports_assignment_id
                             UNIQUE (tenant_id, assignment_id, id),

    -- 다른 회사의 업무 배정 참조 방지
                         CONSTRAINT fk_reports_assignment
                             FOREIGN KEY (tenant_id, assignment_id)
                                 REFERENCES task_assignments (tenant_id, id),

    -- 제출자의 회사 소속 참조
                         CONSTRAINT fk_reports_submitter
                             FOREIGN KEY (tenant_id, submitted_by)
                                 REFERENCES tenant_memberships (tenant_id, user_id),

    -- 검토자의 회사 소속 참조
                         CONSTRAINT fk_reports_reviewer
                             FOREIGN KEY (tenant_id, reviewed_by)
                                 REFERENCES tenant_memberships (tenant_id, user_id),

    -- 제출 회차는 반드시 1 이상
                         CONSTRAINT chk_reports_revision
                             CHECK (revision_no > 0),

    -- 허용된 보고서 상태만 저장 가능
                         CONSTRAINT chk_reports_status
                             CHECK (status IN (
                                               'SUBMITTED',
                                               'APPROVED',
                                               'REJECTED'
                                 )),

    -- 보고서 상태에 따른 검토 정보 검증
                         CONSTRAINT chk_reports_review
                             CHECK (
                                 (
                                     status = 'SUBMITTED'
                                         AND reviewed_by IS NULL
                                         AND reviewed_at IS NULL
                                         AND rejection_reason IS NULL
                                     )
                                     OR
                                 (
                                     status = 'APPROVED'
                                         AND reviewed_by IS NOT NULL
                                         AND reviewed_at IS NOT NULL
                                         AND rejection_reason IS NULL
                                     )
                                     OR
                                 (
                                     status = 'REJECTED'
                                         AND reviewed_by IS NOT NULL
                                         AND reviewed_at IS NOT NULL
                                         AND rejection_reason IS NOT NULL
                                         AND CHAR_LENGTH(TRIM(rejection_reason)) > 0
                                     )
                                 ),

    -- 관리자 검토 대기 목록 조회 성능 향상
                         INDEX idx_reports_review_queue
                             (tenant_id, status, submitted_at, id)

) ENGINE=InnoDB
  DEFAULT CHARSET=utf8mb4
  COLLATE=utf8mb4_0900_ai_ci;
-- ==================================================
-- 2. 보고서 첨부파일 테이블 (report_attachments)
-- ==================================================

CREATE TABLE report_attachments (

    -- 첨부파일 고유 ID (자동 증가)
                                    id BIGINT NOT NULL AUTO_INCREMENT,

    -- 첨부파일이 소속된 회사 ID
                                    tenant_id BIGINT NOT NULL,

    -- 첨부파일이 연결될 업무 배정 ID
                                    assignment_id BIGINT NOT NULL,

    -- 연결된 보고서 ID (제출 전에는 NULL)
                                    report_id BIGINT NULL,

    -- 사진을 업로드한 사용자 ID
                                    uploaded_by BIGINT NOT NULL,

    -- 서버에서 생성한 파일 저장 키
                                    storage_key VARCHAR(512)
                                           CHARACTER SET ascii COLLATE ascii_bin
                                        NOT NULL,

    -- 업로드 당시의 원본 파일명
                                    original_name VARCHAR(255) NOT NULL,

    -- 파일의 MIME 타입 (image/jpeg 등)
                                    content_type VARCHAR(100) NOT NULL,

    -- 파일 크기 (바이트 단위)
                                    size_bytes BIGINT NOT NULL,

    -- 첨부파일 상태
    -- STAGED: 임시 업로드
    -- ATTACHED: 보고서에 연결 완료
                                    status VARCHAR(20)
                                           CHARACTER SET ascii COLLATE ascii_bin
                                        NOT NULL DEFAULT 'STAGED',

    -- 임시 파일 만료 시각
    -- 보고서에 연결되면 NULL로 변경
                                    expires_at DATETIME(6) NULL,

    -- 데이터 생성 및 수정 시각 (UTC)
                                    created_at DATETIME(6) NOT NULL,
                                    updated_at DATETIME(6) NOT NULL,

    -- 기본 키
                                    PRIMARY KEY (id),

    -- 파일 저장 키 중복 방지
                                    CONSTRAINT uq_report_attachments_storage_key
                                        UNIQUE (storage_key),

    -- 동일 회사의 업무 배정만 참조 가능
                                    CONSTRAINT fk_report_attachments_assignment
                                        FOREIGN KEY (tenant_id, assignment_id)
                                            REFERENCES task_assignments (tenant_id, id),

    -- 회사와 업무 배정이 일치하는 보고서만 연결 가능
                                    CONSTRAINT fk_report_attachments_report
                                        FOREIGN KEY (tenant_id, assignment_id, report_id)
                                            REFERENCES reports (tenant_id, assignment_id, id),

    -- 업로드한 사용자의 회사 소속 참조
                                    CONSTRAINT fk_report_attachments_uploader
                                        FOREIGN KEY (tenant_id, uploaded_by)
                                            REFERENCES tenant_memberships (tenant_id, user_id),

    -- 비어 있는 파일 저장 방지
                                    CONSTRAINT chk_report_attachments_size
                                        CHECK (size_bytes > 0),

    -- 허용된 첨부파일 상태만 저장 가능
                                    CONSTRAINT chk_report_attachments_status
                                        CHECK (status IN ('STAGED', 'ATTACHED')),

    -- 상태에 따른 보고서 연결 및 만료 시각 검증
                                    CONSTRAINT chk_report_attachments_state
                                        CHECK (
                                            (
                                                status = 'STAGED'
                                                    AND report_id IS NULL
                                                    AND expires_at IS NOT NULL
                                                )
                                                OR
                                            (
                                                status = 'ATTACHED'
                                                    AND report_id IS NOT NULL
                                                    AND expires_at IS NULL
                                                )
                                            ),

    -- 보고서별 첨부파일 조회 성능 향상
                                    INDEX idx_report_attachments_report
                                        (tenant_id, assignment_id, report_id),

    -- 만료된 임시 파일 검색 성능 향상
                                    INDEX idx_report_attachments_expiry
                                        (status, expires_at)

) ENGINE=InnoDB
  DEFAULT CHARSET=utf8mb4
  COLLATE=utf8mb4_0900_ai_ci;
