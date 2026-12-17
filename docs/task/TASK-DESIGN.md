# 業務指示・割当 設計および連携契約

- プロジェクト：TSUNAGU-WORK
- 担当者：担当3（チョン・ウォンジュン）
- Issue：#41
- ブランチ：docs/41-task-design
- 文書バージョン：v0.1
- ステータス：チーム確認前の設計案

## 1. 目的

本社管理者が業務を登録し、複数の支店に配布できるようにする。
各支店の業務割当、担当従業員、進捗状況、期限を管理する。

また、報告担当者（担当4）が業務情報を参照し、業務状態を変更できるように連携契約を定義する。

## 2. 担当範囲

担当3の主な管理対象は以下のとおり。

- tasks：業務指示の原本
- task_assignments：支店ごとの業務割当
- 業務登録・変更・配布・キャンセル
- 従業員の指定
- 業務割当の照会
- 業務進捗ダッシュボード

notificationsは担当4と共同で仕様および実装担当を協議する。

## 3. データベース設計案

### 3.1 tasks

業務指示の原本を管理するテーブル。

| カラム | データ型 | 説明 |
|---|---|---|
| id | BIGINT | 主キー |
| tenant_id | BIGINT | 会社ID |
| created_by | BIGINT | 作成者 |
| title | VARCHAR(200) | 業務タイトル |
| content | TEXT | 業務内容 |
| due_at | DATETIME(6) | 提出期限 |
| status | VARCHAR(20) | DRAFT / PUBLISHED / CANCELLED |
| published_at | DATETIME(6) | 配布日時 |
| cancelled_at | DATETIME(6) | キャンセル日時 |
| created_at | DATETIME(6) | 作成日時 |
| updated_at | DATETIME(6) | 更新日時 |
| version | BIGINT | 楽観的ロック用 |

### 3.2 task_assignments

支店ごとの業務割当を管理するテーブル。

| カラム                  | データ型 | 説明             |
|----------------------|---|----------------|
| id                   | BIGINT | 主キー            |
| tenant_id            | BIGINT | 会社ID           |
| task_id              | BIGINT | 業務ID           |
| branch_id            | BIGINT | 支店ID           |
| tenant_membership_id | BIGINT | 担当従業員の所属ID     |
| assigned_by          | BIGINT | 割当実行者のusers.id |
| status               | VARCHAR(24) | 業務進捗状態         |
| assigned_at          | DATETIME(6) | 割当日時           |
| created_at           | DATETIME(6) | 作成日時           |
| updated_at           | DATETIME(6) | 更新日時           |s
| version              | BIGINT | 楽観的ロック用        |

### 3.3 制約および注意事項

- tenant_idによって会社単位のデータ分離を行う。
- task_assignmentsは1業務につき1支店1レコードを基本とする。
- tenant_membership_idがNULLの場合は支店共通業務とする。
- 外部キーはV2組織DBの反映後に調整する。
- 実際のMigration番号はチームリーダーと協議する。

## 4. 業務状態の管理案

### tasks

- DRAFT：作成済み・未配布
- PUBLISHED：配布済み
- CANCELLED：キャンセル済み

### task_assignments

- ASSIGNED：割当済み
- IN_REVIEW：確認中
- APPROVED：承認済み
- REJECTED：差し戻し
- CANCELLED：キャンセル済み

状態遷移の詳細は担当4と協議して確定する。

## 5. API設計

TASK-API-01〜09 は認証済みの `TENANT` スコープを要求する。処理にはトークンの選択中テナントを使用し、パスの `tenantId` と異なる場合は `403 TASK_ACCESS_DENIED` を返す。

| API ID | Method | Endpoint | 機能 |
|---|---|---|---|
| TASK-API-01 | POST | /api/tenants/{tenantId}/tasks | 業務登録 |
| TASK-API-02 | GET | /api/tenants/{tenantId}/tasks | 業務一覧 |
| TASK-API-03 | GET | /api/tenants/{tenantId}/tasks/{taskId} | 業務詳細 |
| TASK-API-04 | PATCH | /api/tenants/{tenantId}/tasks/{taskId} | 業務更新 |
| TASK-API-05 | POST | /api/tenants/{tenantId}/tasks/{taskId}/publish | 業務配布 |
| TASK-API-06 | POST | /api/tenants/{tenantId}/tasks/{taskId}/cancel | 業務キャンセル |
| TASK-API-07 | PATCH | /api/tenants/{tenantId}/assignments/{assignmentId}/assignee | 担当者指定 |
| TASK-API-08 | GET | /api/tenants/{tenantId}/assignments | 割当一覧 |
| TASK-API-09 | GET | /api/tenants/{tenantId}/assignments/{assignmentId} | 割当詳細 |
| TASK-API-10 | GET | /api/dashboard/tasks | 業務ダッシュボード（予定） |

## 6. 権限・連携契約

### 担当1（キム・ジフン）との連携

- `AuthenticatedUser` の `userId()` と `requireTenantId()` を利用する。
- 監査日時は `BaseTimeEntity` を使用する。

### 担当2（チャン・ウンジ）との連携

- MembershipAccess
- 有効な会社・支店の確認
- 支店に所属する従業員の確認
- 外部キーおよび所属権限の確認

### 担当4（ムン・ジェヒョク）との連携

以下のインターフェースを連携候補とする。

```java
public interface AssignmentAccess {
    AssignmentView requireAccessible(Actor actor, Long assignmentId);
}

public interface AssignmentTransitions {
    void transition(
        Actor actor,
        Long assignmentId,
        AssignmentStatus expected,
        AssignmentStatus next
    );
}
```

上記のメソッド名・引数・戻り値は提案であり、担当4との協議後に確定する。

## 7. 権限ルール案

- 業務原本の登録・更新・配布・キャンセル：HQ_ADMIN
- 業務一覧・詳細：会社および役割の権限範囲内
- 業務配布（`DISTRIBUTE_TASK`）：HQ_ADMIN。対象店舗の個別所属は不要。
- 担当者指定（`ASSIGN_TASK`）：対象店舗に有効な所属を持つ HQ_ADMIN または対象店舗の MANAGER。担当者にも対象会社と店舗の有効な所属が必要。
- STAFF：所属支店の共通業務または本人指定業務を参照
- 他社データへのアクセスは禁止する。

## 8. 同時実行・キャンセル処理

- versionによる楽観的ロックを基本案とする。
- 配布・キャンセル時は状態を再確認する。
- 配布対象の支店確認と割当生成は同一トランザクションで処理する。
- 報告履歴が存在する業務のキャンセル条件は担当4と協議する。
- 状態競合時は409エラーを返す方式を検討する。

## 9. 今後の協議事項

1. 担当2と外部キー・所属・権限の連携を確認する。
2. 担当4と業務状態遷移・キャンセル・報告履歴の連携を確認する。
3. AssignmentAccessおよびAssignmentTransitionsの契約を確定する。
4. V2組織DBの反映状況を確認する。
5. チーム合意後にDB MigrationとAPI実装を進める。

## 10. 作業方針

本書はv0.1の設計案である。
チームメンバーとの協議結果を反映し、必要に応じて更新する。
実装完了前にAPI・DB・権限・状態遷移の整合性を確認する。
