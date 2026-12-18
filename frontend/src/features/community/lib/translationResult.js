// 翻訳の応答が、今見ている対象（投稿またはコメント）・原文の version・選んだ言語と
// すべて一致するときだけ返す。一致しなければ古い翻訳なので表示しない
export function currentTranslation(result, { idField, id, sourceVersion, targetLanguage }) {
  if (!result) return null
  if (String(result[idField]) !== String(id)) return null
  if (result.sourceVersion !== sourceVersion) return null
  if (result.targetLanguage !== targetLanguage) return null
  return result
}