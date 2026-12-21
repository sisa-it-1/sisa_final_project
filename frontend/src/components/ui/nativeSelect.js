// ネイティブ <select> の共通スタイル。Input と高さ・枠線・文字サイズをそろえる。
// 長い店舗名の option があっても親要素の幅を超えないように w-full・min-w-0・max-w-full を付ける。
// モバイルでは text-base（16px）にして、iOS の入力時の自動ズームを避ける。
export const nativeSelectClassName =
  "h-9 w-full min-w-0 max-w-full rounded-md border border-input bg-card px-3 text-base shadow-xs disabled:cursor-not-allowed disabled:opacity-60 aria-invalid:border-destructive max-md:h-11 md:text-sm"
