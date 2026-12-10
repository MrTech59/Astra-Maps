package com.astramaps.app.data.search

import java.text.Normalizer

/**
 * Turns raw user input into a safe FTS4 `MATCH` expression.
 *
 * `PoiSearchDao.search` passes its argument straight into `MATCH`, which parses
 * it as a query expression: an unescaped quote, asterisk, parenthesis or the
 * word `NEAR` from a user's clipboard is a syntax error or an unintended
 * operator, and a malformed expression throws `SQLiteException` straight out of
 * Room. The sanitizer is therefore the only place user text is allowed to touch
 * the FTS index.
 *
 * The output is a conjunction of prefix terms: every token becomes `token*` and
 * the terms are joined with spaces, which FTS4 reads as implicit AND. That is
 * the same shape the prebuilt-index verifier queries with (`"brandenburg*"`),
 * so local search and the pack toolchain agree on semantics.
 *
 * Tokenisation folds diacritics away (`Köpenick` → `kopenick*`) before the
 * terms are built. Note the honest limitation: Room's `@Fts4` table uses the
 * *simple* tokenizer, which splits indexed text at non-ASCII characters, so a
 * folded full token cannot match a name the tokenizer split — the pack's
 * prebuilt indexes (unicode61 + `remove_diacritics=2` on the host) are where
 * full diacritic folding actually lands. Folding here is still correct: it is
 * exactly what unicode61 would do, so the same query text works against both
 * indexes, and switching the entity tokenizer to unicode61 (a schema bump for
 * a later phase) needs no sanitizer change.
 *
 * Returns `null` when the input carries no usable token, so the caller can
 * skip the query entirely instead of passing a bare `*` (which FTS4 rejects)
 * or an empty string (which matches nothing).
 */
object SearchQuerySanitizer {

    fun sanitize(raw: String): String? {
        val folded = Normalizer.normalize(raw, Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .lowercase()

        val terms = Regex("[a-z0-9_]+").findAll(folded)
            .map { "${it.value}*" }
            .toList()

        return terms.takeIf { it.isNotEmpty() }?.joinToString(" ")
    }
}
