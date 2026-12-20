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

TASK-API-01〜10 は認証済みの `TENANT` スコープを要求する。処理にはトークンの選択中テナントを使用し、パスの `tenantId` と異なる場合は `403 TASK_ACCESS_DENIED` を返す。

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
| TASK-API-10 | GET | /api/tenants/{tenantId}/dashboard | 業務ダッシュボード |
| TRN-API-04 | POST | /api/tenants/{tenantId}/tasks/{taskId}/translations | 業務指示の翻訳（本社管理者、8.8） |
| TRN-API-05 | POST | /api/tenants/{tenantId}/assignments/{assignmentId}/translations | 割当業務の業務指示の翻訳（8.8） |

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

以下はT07（PR #137）で実装・検証済みの公開連携契約である。
報告ドメインはTaskドメインのRepositoryやEntityを直接変更せず、
公開インターフェースを経由して連携する。

### 公開インターフェース

```java
public interface AssignmentAccess {
    AssignmentView requireAccessible(
        AssignmentActor actor,
        Long assignmentId);
}

public interface AssignmentMutationAccess {
    AssignmentView requireForMutation(
        AssignmentActor actor,
        Long assignmentId);
}

public interface AssignmentAttachmentCleanupAccess {
    void lockForAttachmentCleanup(
        Long tenantId,
        Long assignmentId);
}

public interface AssignmentTransitions {
    void transition(
        AssignmentActor actor,
        Long assignmentId,
        TaskAssignmentStatus expected,
        TaskAssignmentStatus next,
        Long expectedVersion);
}
```

```java
public record AssignmentView(
    Long assignmentId,
    Long tenantId,
    Long branchId,
    Long assigneeMembershipId,
    TaskAssignmentStatus status,
    Long version,
    boolean canSubmit,
    boolean canReview) {}
```

公開インターフェースおよびAssignmentViewは
`com.sisa.domain.task.api`に配置する。
`AssignmentActor`は`com.sisa.domain.task.service`、
`TaskAssignmentStatus`は`com.sisa.domain.task.entity`を使用する。

### インターフェースの責務

| インターフェース | 責務 | トランザクション |
|---|---|---|
| AssignmentAccess | 割当の参照・閲覧権限確認 | REQUIRED / readOnly |
| AssignmentMutationAccess | Task・Assignmentの書込みロック取得と閲覧権限確認 | MANDATORY |
| AssignmentTransitions | 操作別権限・version・状態の最終検証と状態遷移 | REQUIRED |
| AssignmentAttachmentCleanupAccess | 内部添付ファイル整理処理用のロック取得 | MANDATORY |

- `requireAccessible`は書込みロックを取得しない。
- `requireForMutation`は既存の書込み可能なトランザクションを必須とする。
- トランザクションが存在しない場合はMANDATORYにより拒否する。
- readOnlyトランザクションからの変更用アクセスも拒否する。
- `requireForMutation`は閲覧権限を確認するが、操作別の最終認可を代替しない。
- `transition`は同一トランザクションに参加し、状態変更後に`saveAndFlush`を実行する。
- `saveAndFlush`はコミットではない。外側のトランザクションが失敗した場合は状態とversionもロールバックされる。

### 認証・認可

- 認証済みTENANTスコープの情報からAssignmentActorを解決する。
- tenantId、userId、所属情報をリクエスト本文から信頼して取得しない。
- すべての割当・親Task検索にtenantIdを使用する。
- 閲覧は本社管理者、対象支店の管理者、または本人指定・支店共通割当の対象スタッフに限定する。
- 提出は対象支店のスタッフで、本人指定または支店共通割当の場合に許可する。
- 提出時はMembershipAccessのEXECUTE_TASKを確認する。
- 承認・差戻しは本社管理者または対象支店の管理者に限定し、REVIEW_TASKを確認する。
- 操作別認可はversion・状態競合の判定より先に実施する。

### 状態遷移

| 現在状態 | 次状態 | 操作 |
|---|---|---|
| ASSIGNED | IN_REVIEW | 初回提出 |
| REJECTED | IN_REVIEW | 再提出 |
| IN_REVIEW | APPROVED | 承認 |
| IN_REVIEW | REJECTED | 差戻し |

すべての状態遷移において親TaskはPUBLISHEDでなければならない。
上記以外の状態遷移は許可しない。

### AssignmentViewの判定フラグ

`canSubmit`は以下の条件を満たす場合にtrueとなる。

- 親TaskがPUBLISHED。
- 割当状態がASSIGNEDまたはREJECTED。
- 対象支店のスタッフである。
- 本人指定または支店共通割当である。

`canReview`は以下の条件を満たす場合にtrueとなる。

- 親TaskがPUBLISHED。
- 割当状態がIN_REVIEW。
- 本社管理者または対象支店の管理者である。
- MembershipAccessによるREVIEW_TASKの確認に成功する。

これらは画面表示および事前判定用の情報であり、
最終的な操作認可を保証するものではない。
特にcanSubmitはEXECUTE_TASKの最終確認を代替しない。
実際の変更時にはtransitionで再検証する。

### エラー契約

| エラーコード | HTTP | 条件 |
|---|---:|---|
| TASK_NOT_FOUND | 404 | 対象テナント内に割当または親Taskが存在しない |
| TASK_ACCESS_DENIED | 403 | 不正な引数、閲覧・操作権限不足 |
| TASK_VERSION_CONFLICT | 409 | expectedVersionと現在のversionが不一致 |
| TASK_INVALID_STATUS | 409 | 不正な状態遷移、現在状態不一致、親Taskが非PUBLISHED |

MembershipAccessから発生する組織ドメインのBusinessExceptionは、
既存の共通エラー処理に従う。
すべての認可エラーをTASK_ACCESS_DENIEDへ変換するわけではない。

有効な状態遷移要求に対する検証順序は以下のとおりとする。

1. 引数検証。
2. テナント単位の対象検索およびロック取得。
3. 閲覧権限・操作別権限確認。
4. expectedVersion確認。
5. 現在の割当状態確認。
6. 親TaskのPUBLISHED確認。
7. 状態変更およびflush。

許可されていない状態遷移の組合せは、
閲覧権限確認後にTASK_INVALID_STATUSとして拒否する。

## 7. 権限ルール案

- 業務原本の登録・更新・配布・キャンセル：HQ_ADMIN
- 業務一覧・詳細：会社および役割の権限範囲内
- 業務配布（`DISTRIBUTE_TASK`）：HQ_ADMIN。対象店舗の個別所属は不要。
- 担当者指定（`ASSIGN_TASK`）：対象店舗に有効な所属を持つ HQ_ADMIN または対象店舗の MANAGER。担当者にも対象会社と店舗の有効な所属が必要。
- STAFF：所属支店の共通業務または本人指定業務を参照
- 他社データへのアクセスは禁止する。

## 8. 同時実行・キャンセル処理

### 8.1 ロック取得順序

複数ドメインにまたがる変更処理では以下の順序を使用する。

```text
Task
  -> TaskAssignment
    -> Report
      -> ReportAttachment (ID昇順)
```

Task側ではテナント条件付きのスカラー検索で親Task IDを取得し、
Task、TaskAssignmentの順にPESSIMISTIC_WRITEロックを取得する。
ロック取得後に親子関係を再確認する。

AssignmentTransitionsと担当者変更処理は同じTask優先の
ロック取得順序を使用する。

複数のAssignmentまたはAttachmentをロックする場合は、
同一種類の対象をID昇順で取得する。
Report側のロック順序は連携契約であり、
Report実装側での遵守および統合検証が必要である。

### 8.2 トランザクション境界

報告の提出・再提出・承認・差戻しは、
外側の書込み可能なREQUIREDトランザクション内で処理する。

1. 認証済みActorを解決する。
2. AssignmentMutationAccess.requireForMutationを呼び出す。
3. Task・Assignmentのロック取得後にReport・Attachmentをロックする。
4. 操作別権限、対象の関連、状態、必要なversionを検証する。
5. Report・AttachmentのDB変更を行う。
6. AssignmentTransitions.transitionで最終検証と状態遷移を行う。
7. すべて成功した場合に外側のトランザクションをコミットする。

ReportおよびAssignmentのDB変更を別々のREQUIRES_NEW
トランザクションに分離してはならない。

途中で失敗した場合はDB変更全体をロールバックする。
例外を握りつぶして部分的にコミットしてはならない。

外部ファイルストレージおよび通知送信は、
DBトランザクションと同一のACID境界には含まれない。
補償処理およびコミット後処理はReport側で設計する。

### 8.3 versionによる競合制御

悲観的ロックとversionによる楽観的競合検証を併用する。

- 提出・再提出時はクライアントのassignmentVersionを検証する。
- 古いクライアントversionを最新のDB versionに置き換えてはならない。
- 承認・差戻し時はReport自身のversionも独立して検証する。
- AssignmentTransitionsには検証済みのAssignment versionを渡す。
- Report versionをAssignment versionとして使用してはならない。
- レビューAPIがassignmentVersionを受け取らない設計の場合は、
  Reportのversion、最新回次、関連するAssignmentの状態をロック下で
  検証した上で取得したAssignment versionを使用する。
- version競合時に自動で最新versionへ差し替えて再実行しない。

担当者変更処理は権限、状態、versionの順で確認する。
状態遷移処理は権限、version、状態の順で確認する。

### 8.4 永続化コンテキストの注意事項

変更対象のTask・Assignment・Report・Attachment Entityを
ロック取得前に同一永続化コンテキストへ先行ロードしない。

既に管理状態となっているEntityについて、
悲観的ロックの取得だけで全属性の最新性が保証されるとは限らない。

現在の公開APIは任意の先行ロードや同時所属変更に対する
完全な最新性を保証するものではない。
このような利用方法が必要な場合は別途設計・検証する。

### 8.5 配布・キャンセル

- 配布・キャンセル時はロック下で状態を再確認する。
- 配布対象支店の確認と割当生成は同一トランザクションで処理する。
- 現行のTaskキャンセル処理はDRAFTを対象とする。
- 報告履歴を持つ配布済みTaskのキャンセル拡張は本PRの対象外とする。

### 8.6 検証結果と残課題

PR #137ではMySQL 8.4 / Testcontainersを用いた
AssignmentTransitionServiceIntegrationTestを29件追加した。

| 検証分類 | テスト数 |
|---|---:|
| 状態遷移・認可・version・テナント分離 | 12 |
| 同時状態遷移・ロック競合 | 5 |
| 担当者変更と提出の競合 | 4 |
| 外側のトランザクション・ロールバック | 8 |
| 合計 | 29 |

Commit 3の全Backend回帰検証結果：

- 全3355件、3354件成功、失敗0件、エラー0件、既存Skip 1件。
- Taskドメイン151件成功。
- 既存テストの削除・結果変更なし。
- Auth、Organization、Global Securityの回帰なし。
- SpotlessおよびGit diff check成功。

残課題：

- 実際のReport・Attachmentを含むドメイン間の原子性検証。
- Report側のロック取得順序および認可契約の統合検証。
- 外部ストレージの補償処理と通知のコミット後処理。
- 先行ロード済みEntityや同時所属変更に関する最新性の追加検証。

同時実行テストは検証した競合パターンにおける
整合性を確認するものであり、すべての実行順序に対する
デッドロック不在やDB内部の正確な待機位置を証明するものではない。

### 8.7 報告ドメインとの統合検証および添付ファイル整理

PR #148マージ後の統合作業で、
AssignmentAttachmentCleanupAccessを追加した。

このインターフェースは信頼された内部処理専用である。
一般利用者の認可を代替せず、公開HTTP APIは提供しない。

- tenantIdとassignmentIdは正の値とする。
- 既存の書込み可能なSpringトランザクションを必須とする。
- テナント条件付き検索により親Task IDを取得する。
- Task、TaskAssignmentの順に書込みロックを取得する。
- ロック取得後に対象テナントおよび親子関係を再確認する。
- Assignmentの状態とversionを変更しない。
- ロックは呼出元トランザクションの終了まで保持する。

ReportAttachmentCleanupAccessAdapterから利用する。
添付メタデータの削除、期限の再確認、物理ファイルの削除は
Reportドメインの責務である。

ReportのDBコミットが確認された後に物理ファイルを削除する。
自動整理はデフォルトの設定およびDocker Composeでは無効とする。

Task 157件、Report 344件の合計501件が成功した。
AssignmentTransitionServiceIntegrationTestは35件、
ReportWorkflowApiIntegrationTestは17件が成功した。

報告提出・承認・差戻しの原子性および検証した並行処理の
整合性を確認した。ただし、すべての実行順序に対する
デッドロック不在を保証するものではない。

物理ファイル削除の永続的な再試行、孤立ファイルの照合、
複数インスタンス運用および通知連携は残課題とする。

詳細は[報告API設計](../report/api-design.md)を参照する。

### 8.8 業務指示の翻訳（TRN-API-04 / TRN-API-05、#206）

業務指示のタイトル・本文を、共通翻訳サービスで韓国語・日本語・英語に翻訳する。翻訳文は保存せず、業務・割当も変更しない。DB Migration はない。

#### API

| API ID | 画面 | 認可（既存の詳細取得と同じ） |
|---|---|---|
| TRN-API-04 | 業務詳細（本社管理者） | `TaskActorResolver` + `TaskService.getDetail`（HQ_ADMIN、選択中テナント） |
| TRN-API-05 | 割当業務詳細 | `AssignmentActorResolver` + `AssignmentService.getDetail`（本社管理者、管理店舗の店長、本人担当または店舗共通の STAFF、`VIEW_TASK`） |

- Request：`{"targetLanguage":"ko"}`（`ko` / `ja` / `en`、`@NotBlank`）
- Response（TRN-API-04）：`taskId`, `sourceVersion`, `targetLanguage`, `translatedTitle`, `translatedContent`
- Response（TRN-API-05）：上記に `assignmentId` を加える
- `sourceVersion` は常に業務（Task）の version。割当の version は使わない
- 本文が null・空・空白のみの場合は外部 API を呼ばず、`translatedContent` は `null`
- ID は業務 API と同じく JSON の数値（Long）。`Cache-Control: no-store`
- 新しい権限モデル・エラーコードは作らない。両 API は `TENANT` Scope・CSRF・パスの `tenantId` 一致を既存の業務 API と同じく要求する

#### 処理順序とトランザクション

1. Actor の確認（既存の Resolver）
2. 既存の詳細取得（読み取り専用トランザクション内で権限確認・原文・version を取得し、終了する）
3. 言語の確認（`TRN_LANGUAGE_UNSUPPORTED`）
4. `TranslationRateLimiter.acquire` を1回（投稿・コメント・業務報告と合算で分あたり5回）
5. タイトルを翻訳し、本文があれば本文を翻訳

`TaskTranslationService` はトランザクションを開かないため、外部 API の待ち時間中に DB トランザクションを保持しない。権限エラー・存在しない業務・未対応言語では回数を数えず、翻訳 API も呼ばない。タイトルまたは本文の翻訳に失敗した場合は例外をそのまま返し、一部だけ翻訳した結果は返さない。Redis で回数を確認できない場合は既存どおり Fail-Closed（`TRN_RATE_LIMIT_UNAVAILABLE`）。

| 状況 | HTTP | code |
|---|---|---|
| パスと選択中テナントの不一致、権限なし | 403 | `TASK_ACCESS_DENIED` |
| 他社・存在しない業務または割当 | 404 | `TASK_NOT_FOUND` |
| 未対応言語 / 言語が空・不正な JSON | 400 | `TRN_LANGUAGE_UNSUPPORTED` / `COMMON_VALIDATION_FAILED`・`COMMON_MALFORMED_JSON` |
| 回数超過 | 429 | `TRN_RATE_LIMITED` |
| Redis 障害 / 翻訳提供者の障害 | 503 | `TRN_RATE_LIMIT_UNAVAILABLE` / `TRN_PROVIDER_UNAVAILABLE` |

#### 割当詳細の taskVersion

`AssignmentDetailResponse` の末尾に `taskVersion`（業務の version）を追加した。既存の `version` は割当の version のままで、担当者変更の楽観ロックに使い続ける。割当画面の翻訳は `taskVersion` と応答の `sourceVersion` を比較する。

#### 画面

- 業務詳細・割当業務詳細の下部に翻訳欄（言語選択、翻訳ボタン、翻訳中表示、「機械翻訳」ラベル、原文を表示、エラー案内）を置く。業務報告の翻訳（TRN-API-03）と同じ操作にそろえる
- 自動では翻訳しない。`retry: false`、同期ゲート（`createActionGate`）で連続クリックを1件にまとめ、翻訳中は言語を変更できない
- 表示中の会社（要求時の `tenantId` を結果に記録して照合）・業務 ID・割当 ID・業務の version・言語がすべて一致する結果だけを表示する
- 翻訳した原文が表示中より新しい場合は、翻訳を出さずに再読み込みを案内する（自動で再翻訳しない）。再読み込み後に version が一致すれば同じ結果を表示する
- 会社・利用者・業務・割当が変わると既存の詳細画面の key により画面ごと作り直されるため、前の翻訳は残らない
- 翻訳対象は保存済みの原文。下書きの未保存の入力は翻訳しない

#### 検証結果（2026-12-20、ローカル macOS）

| 項目 | Baseline（f810538） | #206 |
|---|---|---|
| Backend テスト（`clean build`） | 4149（失敗 0、エラー 0、スキップ 1） | 4188（失敗 0、エラー 0、スキップ 1） |
| Line / Branch カバレッジ | 96.96% / 87.57% | 96.98% / 87.71% |
| Instruction / Method / Class | 96.32% / 96.95% / 99.71% | 96.36% / 96.97% / 99.71% |
| Frontend テスト | 1072 | 1090（失敗 0） |
| Spotless / ESLint / Vite build | 成功 | 成功 |

- 追加した Backend テスト：Service 単体 15、Controller（`@WebMvcTest` + 実 SecurityConfig）7、統合（実 Security・MySQL・Redis、Testcontainers）17。新規クラスの行・分岐カバレッジは 100%
- スキップ 1 件は `AzureTranslationClientIntegrationTest`（環境変数 `AZURE_TRANSLATOR_KEY` がない場合はスキップする既存のテスト）
- Redis の回数カウントは既存の Lua（`INCR` 後に上限と比較）のため、拒否された 6 回目もカウンターは 6 になる（既存の仕様どおり）
- 開発環境（Docker）で backend を再ビルドし、Nginx 経由で未認証 401・CSRF なし 403 を確認した

##### 自動テストで検証した範囲

| 観点 | 検証したテスト |
|---|---|
| スタッフ・店長・本社管理者の権限（他スタッフ担当・他店舗・本社用 API・非アクティブ所属） | 統合テスト（実 Security・MySQL・Redis） |
| テナント分離（パスのテナント不一致、他社の業務・割当） | 統合テスト、Controller テスト |
| 認証・CSRF・ACCOUNT Scope | 統合テスト、Controller テスト |
| 呼び出し回数（1 リクエスト 1 回、業務・割当で共有、6 回目 429、権限・言語エラーでは数えない、Redis 障害） | 統合テスト、Service 単体テスト |
| 原文の version（業務の version、割当の version と区別） | 統合テスト、Service 単体テスト、Frontend テスト |
| 提供者障害・一部失敗で結果を返さない、業務・割当の不変 | 統合テスト、Service 単体テスト |
| 会社・業務・割当・言語・version が一致する結果だけ表示、再読み込み案内、重複要求の防止、自動再翻訳なし | Frontend テスト（純粋関数とソース検証） |

##### 手動 E2E（実 Azure、ローカル開発環境、2026-12-20）

実施した範囲：本社管理者の業務詳細画面のみ。

- 日本語の業務指示（タイトル・本文）を韓国語に翻訳し、画面に表示できた
- 原文はそのまま表示され、「機械翻訳」ラベルと言語選択が表示された
- 実際の Azure Translator を呼び出し、画面と連携できた
- 日本語と他言語が混在したタイトルでは、機械翻訳の品質がやや下がる場合があった（API・画面の連携は正常）

スクリーンショットは添付していない。

##### 未実施（後続の運用 E2E で確認する）

以下は手動 E2E を実施していない。自動テストでは検証済みだが、実画面・実 Azure での確認は後続の運用 E2E とする。

- 割当業務詳細での翻訳（担当スタッフ）と、報告作成画面への遷移
- 割当されていないスタッフ・他店舗・他社の利用者による画面からのアクセス
- 回数超過・提供者障害時の画面の案内
- 連続クリック、翻訳中の言語変更・会社切替・業務の変更、原文の version 不一致時の再読み込み案内
- 英語への翻訳

## 9. 今後の協議事項

1. 担当2と外部キー・所属・権限の連携を確認する。
2. 担当4と業務状態遷移・キャンセル・報告履歴の連携を確認する。
3. AssignmentAccess、AssignmentMutationAccessおよびAssignmentTransitionsの公開契約はT07で実装済み。Report側の統合検証を実施する。
4. V2組織DBの反映状況を確認する。
5. 既存DB MigrationおよびAPI実装を基準に、未実装機能の追加は別途チームで合意する。

## 10. 作業方針

本書はv0.1の設計案である。
チームメンバーとの協議結果を反映し、必要に応じて更新する。
実装完了前にAPI・DB・権限・状態遷移の整合性を確認する。
