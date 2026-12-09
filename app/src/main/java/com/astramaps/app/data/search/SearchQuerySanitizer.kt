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
 * term is built. The FTS4 table Room generates uses the simple tokenizer,
 * which does not fold case or accents; the pack's prebuilt indexes are built
 * with `unicode61` + `remove_diacritics=2` on the host, and matching its
 * folding here is what lets ASCII-typed queries find accented names.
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
