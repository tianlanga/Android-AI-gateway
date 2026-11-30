package dev.aigw.core.security

/** Masks secrets already present in request content; never inspects the process environment. */
internal object SecretAssignments {
    private const val NAME = "(?:[A-Za-z0-9_]*(?:API_?KEY|ACCESS_?KEY|PRIVATE_?KEY|TOKEN|SECRET|PASSWORD|PASSWD)|[A-Za-z0-9_]+_PAT)"
    private val sensitiveName = Regex(NAME, RegexOption.IGNORE_CASE)
    private val assignment = Regex(
        """(?im)(?<![\w])(["']?$NAME["']?[ \t]*[:=][ \t]*)(?:"(?:\\.|[^"\\\r\n])*"|'[^'\r\n]*'|[^\s,;\]}]+)""",
    )
    private val bearer = Regex("""(?i)\b(Bearer[ \t]+)[A-Za-z0-9._~+/=-]+""")
    const val MASK = "[REDACTED]"

    fun sensitiveField(name: String) = sensitiveName.matches(name)

    fun mask(text: String): String = bearer.replace(assignment.replace(text) { match ->
        val prefix = match.groupValues[1]
        val quote = match.value.getOrNull(prefix.length)
        if (quote == '\'' || quote == '"') "$prefix$quote$MASK$quote" else prefix + MASK
    }) { match -> match.groupValues[1] + MASK }
}
