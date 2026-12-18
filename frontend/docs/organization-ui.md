# O09 組織管理画面

## 実装概要

組織管理の8画面をMockデータで実装した。
React、React Hook Form、Zod、既存共通UIを使用し、
日本語・韓国語およびレスポンシブ表示に対応した。

## 実装画面

| ID | 画面 | ルート |
| --- | --- | --- |
| ORG-01 | 会社選択 | /tenants/select |
| ORG-02 | 招待受諾 | /invite |
| ORG-03 | 会社登録・設定 | /tenants/new, /organization/settings |
| ORG-04 | 店舗一覧・詳細 | /organization/branches, /organization/branches/:branchId |
| ORG-05 | 店舗登録・編集 | /organization/branches/new, /organization/branches/:branchId/edit |
| ORG-06 | スタッフ一覧 | /organization/members |
| ORG-07 | 所属・権限編集 | /organization/members/:membershipId/edit |
| ORG-08 | 招待管理 | /organization/invitations |

## 実装方針

- 組織管理画面は開発環境の保護ルート内に限定する。
- 既存の認証処理および共通UIを変更しない。
- 会社名・店舗名・招待情報の入力検証を実装する。
- 招待トークンはURLフラグメントから取得し、URLから除去する。
- トークンをlocalStorageやsessionStorageに保存しない。
- Mockデータの変更内容はメモリ上で管理する。

## 検証結果

| 項目 | 結果 |
| --- | --- |
| 組織管理テスト | 49件成功 |
| フロントエンド全体テスト | 507件成功 |
| ESLint | 成功 |
| Vite Build | 成功 |
| npm audit | 脆弱性0件 |

## 今後の対応

- O05〜O08の実APIとの連携
- AUTH-API-09による会社選択・切替
- 会社切替時の認証状態およびキャッシュ管理
- 会社ごとの店舗・所属データの分離
- 招待リンクからログイン・会員登録後の復帰
- 実際の認証情報に基づく権限別UIとエラー処理
- 実API連携後のE2Eテスト

現時点ではMock UIの実装であり、実APIとの連携は未実施。
招待発行用と招待受諾用のMockデータは独立している。
