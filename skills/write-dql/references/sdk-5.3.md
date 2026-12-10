# DQL in SDK 5.3.0

5.3.0 is the DQL knowledge baseline; the repository harness exercises
`@dittolive/ditto@5.3.0-rc.5`. Earlier syntax and feature gates remain in force.

## String literals

Single-quoted strings now accept a doubled apostrophe: `'O''Reilly'` evaluates to
`O'Reilly`. Double-quoted strings do **not** use doubled double quotes; continue to
use backslash escapes such as `"O\"Reilly"`.

Three legacy spellings remain accepted in 5.3 but are deprecated:

- An unrecognized backslash escape such as `\q` is currently decoded as `q`, but
  will become an error. Write `\\q` for a literal backslash followed by `q`.
- `\'` inside a double-quoted string will become an error; use an unescaped
  apostrophe there. The escape remains supported inside single-quoted strings.
- Unescaped control characters U+0000–U+001F inside double-quoted strings will
  become errors. Use JSON escapes such as `\n`, `\t`, or `\u0000`.

## Numeric equality and correctness fixes

Numerically equal integers and floats, such as `1` and `1.0`, now belong to the
same `GROUP BY` group and count once in `DISTINCT` aggregates. This also applies
to numbers nested inside arrays and objects. Mixed numeric data can therefore
produce fewer groups or lower distinct counts after upgrading.

Other relevant fixes: `HAVING` can again filter on a group key; outer joins apply
`WHERE` conditions that reference fields absent from the join index; inner joins
retain comparisons that combine fields from both sides in one operand; and deeply
nested expressions or long predicate chains fail with parse errors instead of
crashing the process.

Source: [draft 5.3 release notes](https://ditto-248bc0d1-releases-5-3.mintlify.site/release-notes).
The DQL harness executes numeric scalar/array/object grouping and `DISTINCT`
checks plus the string-literal cases above on 5.3.0-rc.5.
