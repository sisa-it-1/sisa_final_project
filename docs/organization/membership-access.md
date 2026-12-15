# MembershipAccess 共通所属・権限検証

## 1. 公開インターフェース

パッケージ: `com.sisa.domain.organization.access`

```java
public interface MembershipAccess {

    void requireTenant(Long userId, Long tenantId);

    void requireBranch(
        Long userId, Long tenantId, Long branchId, BranchAction action);
}
```

- requireTenant: 会員・会社・会社所属の有効性を検証する。
- requireBranch: 会社所属に加え、店舗・店舗所属・操作権限を検証する。
- 他ドメインは実装クラスや Repository ではなく、本インターフェースを利用する。

## 2. 権限マトリクス

| BranchAction      | HQ_ADMIN | MANAGER | STAFF |
|-------------------|:--------:|:-------:|:-----:|
| VIEW_BRANCH       |    ○     |    ○    |   ○   |
| UPDATE_BRANCH     |    ○     |    ×    |   ×   |
| VIEW_STAFF        |    ○     |    ○    |   ×   |
| MANAGE_MEMBERSHIP |    ○     |    ○    |   ×   |
| INVITE_STAFF      |    ○     |    ○    |   ×   |
| VIEW_TASK         |    ○     |    ○    |   ○   |
| DISTRIBUTE_TASK   |    ○     |    ×    |   ×   |
| ASSIGN_TASK       |    △     |    ○    |   ×   |
| EXECUTE_TASK      |    ×     |    ○    |   ○   |
| REVIEW_TASK       |    ○     |    ○    |   ×   |
| READ_BOARD        |    △     |    ○    |   ○   |
| WRITE_BOARD       |    △     |    ○    |   ○   |

- ○: 許可 / ×: 不許可 / △: 有効な店舗所属が必要
- 会員・会社・会社所属・対象店舗は ACTIVE が前提。
- HQ_ADMIN は原則として個別の店舗所属を必要としない。
- MANAGER・STAFF は対象店舗の ACTIVE な所属が必要。
- 明示的に許可されていない操作は拒否する。
- 会社共通掲示板は requireTenant で検証する。
- `DISTRIBUTE_TASK` は本社から同一会社の有効な店舗へ業務を配布する操作。HQ_ADMINは店舗所属なしで実行できる。
- `ASSIGN_TASK` は配布済み業務の担当者を指定する操作。HQ_ADMINとMANAGERには対象店舗の有効な所属が必要。

## 3. エラーコード

検証失敗時は BusinessException を送出する。会員と会社IDの入力を確認した後、有効な会社所属を確認し、その後に会社の状態を検証する。有効な所属がない場合は、会社の存在にかかわらず同じエラーを返す。

| HTTP | Error Code              | 条件                                       |
|------|-------------------------|--------------------------------------------|
| 404  | ORG_NOT_FOUND           | 会社IDが未指定、有効な会社所属の確認後に有効な会社が取得できない、対象店舗が存在しない・非活性・他社所属 |
| 403  | ORG_MEMBERSHIP_REQUIRED | 会員・必要な所属が存在しない、または非活性 |
| 403  | ORG_FORBIDDEN           | 操作権限不足                               |

## 4. 利用例

```java
membershipAccess.requireTenant(userId, tenantId);

membershipAccess.requireBranch(userId, tenantId, branchId, BranchAction.DISTRIBUTE_TASK);

membershipAccess.requireBranch(userId, tenantId, branchId, BranchAction.ASSIGN_TASK);
```

## 5. 責務範囲

MembershipAccess は DB 上の所属状態と基本操作権限を検証する。
JWT・SecurityContext は直接参照しない。

以下の検証は呼び出し元が担当する。

- Auth: 認証、scope、選択中の会社 ID の確認。
- Organization: 招待・所属変更対象の役割制限、権限昇格防止。
- Task: 業務の会社・店舗、配布済みかどうか、担当者変更が可能な状態か、指定する会員の有効な店舗所属を確認する。業務の閲覧範囲と本人に指定された業務を実行できるかも検証する。
- Report: 報告状態、自己承認の防止。
- Community: 投稿者、投稿の更新・削除権限の確認。

認証済みの会員 ID を使用し、他社リソースへのアクセスを防止する。

## 6. 関連 Issue

- #95 — O04 共通所属・権限検証の実装
