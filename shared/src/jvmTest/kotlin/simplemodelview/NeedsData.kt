package simplemodelview

import org.junit.Assume.assumeTrue

/** The environment variable a by-hand test needs. Without it the test is reported as skipped, not as passed. */
internal fun needed(variable: String): String {
    val value = System.getenv(variable)
    assumeTrue("$variable is not set", !value.isNullOrEmpty())
    return value!!
}
