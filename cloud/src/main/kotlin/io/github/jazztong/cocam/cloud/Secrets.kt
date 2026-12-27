package io.github.jazztong.cocam.cloud

private const val HIDDEN = "[hidden]"

private val EMAIL = Regex("""[\w.+-]+@[\w-]+(\.[\w-]+)+""")

/** What comes after the address of a web page, which is where sign-ins carry their codes. */
private val QUERY = Regex("""(https?://[^\s?#"']+)[?#][^\s"']*""")
private val NAMED = Regex(
    """((?:token|secret|password|verifier|api[_-]?key|authorization)["']?\s*[:=]\s*["']?(?:bearer\s+)?|bearer\s+)[^\s"',}]+""",
    RegexOption.IGNORE_CASE,
)

/** Keys, tokens and account numbers are long and mix letters with digits, which words and names of buttons do not. */
private val LONG = Regex("""(?=[\w-]*\d)(?=[\w-]*[A-Za-z])[\w-]{24,}(\.[\w-]+)*""")

/** The text without anything that could be used to sign in, or that says whose account it is. */
fun withoutSecrets(text: String) = text
    .replace(QUERY, "$1?$HIDDEN")
    .replace(EMAIL, HIDDEN)
    .replace(NAMED, "$1$HIDDEN")
    .replace(LONG, HIDDEN)
