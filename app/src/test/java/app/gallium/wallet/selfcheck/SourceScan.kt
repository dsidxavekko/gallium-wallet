package app.gallium.wallet.selfcheck

import java.io.File

/** One finding of the self-check: where it is and what is wrong. */
data class Finding(val where: String, val problem: String) {
    override fun toString() = "$where: $problem"
}

/** The repository's own files, read by the security self-check. Never reads build output, `.git` or `docs/`. */
class Repo(val root: File) {

    class SourceFile(val path: String, val text: String) {
        val lines: List<String> get() = text.lines()
    }

    // ".claude" may hold whole copies of the repository (worktrees of a coding tool): they are not this app's sources.
    // "docs" and ".audit" are local, untracked notes; ".dsh-project-memory" is a local index of a coding tool.
    private val skipped = setOf("build", ".git", ".gradle", ".idea", ".claude", "docs", ".audit", ".kotlin", "node_modules", ".dsh-project-memory")

    /** Files that are never text, or never committed (local.properties holds the developer's SDK path). */
    private val notText = setOf("png", "webp", "jpg", "jpeg", "gif", "ico", "aar", "jar", "so", "zip", "apk", "aab")
    private val notCommitted = setOf("local.properties", ".DS_Store")

    private val all: List<File> by lazy {
        root.walkTopDown().onEnter { it.name !in skipped }.filter { it.isFile }.toList()
    }

    private fun relative(file: File) = file.relativeTo(root).invariantSeparatorsPath

    private fun read(file: File) = SourceFile(relative(file), file.readText())

    /** Code and resources that ship in the app: every source set except tests and the debug build type. */
    fun production(vararg extensions: String): List<SourceFile> =
        all.filter { Rules.isShippedSource(relative(it)) && it.extension in extensions }.map(::read)

    /** Files of the debug build type only: they never ship in a release build. */
    fun debugOnly(vararg extensions: String): List<SourceFile> =
        all.filter { "/src/debug/" in "/" + relative(it) && it.extension in extensions }.map(::read)

    /** Build scripts, the version catalog and CI workflows. */
    fun buildFiles(): List<SourceFile> = all.filter {
        val path = relative(it)
        Rules.isBuildScript(it.name) || path == "gradle/libs.versions.toml" || path == "gradle.properties" ||
            (path.startsWith(".github/") && it.extension in setOf("yml", "yaml"))
    }.map(::read)

    fun manifests(): List<SourceFile> =
        all.filter { it.name == "AndroidManifest.xml" && Rules.isShippedSource(relative(it)) }.map(::read)

    /** Every text file of the repository: sources, tests, scripts, the site, documentation and configuration. */
    fun everything(): List<SourceFile> = all.filter { it.extension.lowercase() !in notText && it.name !in notCommitted }.map(::read)

    /** Every file of the repository, by path, including binary ones. */
    fun allPaths(): List<String> = all.filter { it.name !in notCommitted }.map(::relative)

    fun file(path: String): SourceFile = read(File(root, path))

    /** A file the build produced for the self-check (see SelfCheckInputs in app/build.gradle.kts). */
    fun built(property: String): SourceFile {
        val path = checkNotNull(System.getProperty(property)) { "$property is not set: run the self-check through Gradle (:app:testDebugUnitTest)" }
        return SourceFile(path, File(path).readText())
    }

    /** The release manifest after merging every library's manifest: what really ships. */
    fun mergedManifest(): SourceFile = built("gallium.mergedManifest")

    /** group:name:version of every module in the release runtime classpath, transitive ones included. */
    fun runtimeDependencies(): List<String> = built("gallium.runtimeDependencies").lines.map { it.trim() }.filter { it.isNotEmpty() }

    companion object {
        /** The directory with `settings.gradle.kts`: given by Gradle, or found by walking up from the working directory. */
        fun find(): Repo {
            System.getProperty("gallium.repoRoot")?.let { return Repo(File(it)) }
            var dir: File? = File("").absoluteFile
            while (dir != null && !File(dir, "settings.gradle.kts").exists()) dir = dir.parentFile
            return Repo(checkNotNull(dir) { "Can't find the repository root" })
        }
    }
}

/** The patterns the self-check looks for, kept apart from the tests so the tests can prove they work. */
object Rules {

    /** Anything that can put text into logcat, a file or a crash report by itself. */
    val LOGGING = Regex("""android\.util\.Log\b|\bLog\.[a-z]\(|\bprintln\(|\bprint\(|printStackTrace|\bTimber\b|System\.(out|err)\b|HttpLoggingInterceptor""")

    /** Binary floating point: never for money. */
    val FLOATING_POINT = Regex("""\b(Float|Double)(Array|Buffer|Range)?\b|\.toDouble\(|\.toFloat\(|\b\d+\.\d+f\b""")

    /** `BigInteger.TWO` is API 33; the app supports API 31. */
    val BIG_INTEGER_TWO = Regex("""BigInteger\.TWO\b""")

    /** Plain `http://` or `ws://` (the XML namespaces are not connections). */
    val CLEARTEXT_URL = Regex("""\b(http|ws)://(?!schemas\.android\.com|www\.w3\.org|localhost|10\.0\.2\.2)""")

    /** Things that look like credentials. */
    val SECRETS = listOf(
        "a private key block" to Regex("""-----BEGIN [A-Z ]*PRIVATE KEY-----"""),
        "a GitHub token" to Regex("""\bgh[pousr]_[A-Za-z0-9]{30,}|github_pat_[A-Za-z0-9_]{20,}"""),
        "an AWS access key" to Regex("""\bAKIA[0-9A-Z]{16}\b"""),
        "an API secret key" to Regex("""\bsk-[A-Za-z0-9]{32,}"""),
        "a hard-coded credential" to Regex("""(?i)\b(api[_-]?key|secret|passw(or)?d|token)\s*[=:]\s*["'](?!0x[0-9a-fA-F]{40}["'])[^"'$\s]{12,}["']"""),
        "a hard-coded private key or seed" to Regex("""(?i)\b(private|secret|seed|mnemonic)\w*\s*[=:]\s*["'](0x)?[0-9a-f]{64}["']"""),
        "a recovery phrase" to Regex("""["']([a-z]+ +){11,23}[a-z]+["']"""),
    )

    /** Rules that published test vectors (BIP-39 phrases, signing keys) trip on purpose: not applied to test sources. */
    val VECTOR_RULES = setOf("a hard-coded private key or seed", "a recovery phrase")

    /** Writing to the clipboard, through the platform or Compose. */
    val CLIPBOARD_WRITE = Regex("""setPrimaryClip|ClipData\.new\w*\(|\bsetClipEntry\(|LocalClipboard(Manager)?\.current\.setText|\bclipboard\w*\.setText\(""")

    /** Analytics, ads and crash services that would send data about people off the device. None are used. */
    val TRACKERS = listOf(
        "sentry", "firebase", "crashlytics", "appsflyer", "adjust.sdk", "amplitude", "mixpanel", "segment", "flurry",
        "play-services-ads", "com.facebook", "branch.io", "onesignal", "bugsnag", "datadog", "newrelic",
        "play-services-measurement", "play-services-analytics", "google-analytics", "posthog", "aptabase", "instabug",
        "appcenter", "embrace", "heapanalytics", "matomo", "countly", "acra", "privacysandbox", "play-services-ads-identifier",
        "com.google.ads", "androidx.ads",
    )

    /** Published test phrases (BIP-39 vectors, Hardhat/Foundry): public, hold no money, fine in previews and tests. */
    val PUBLIC_TEST_PHRASES = listOf(
        "legal winner thank year wave sausage worth useful legal winner thank yellow",
        "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about",
        "test test test test test test test test test test test junk",
    )

    /**
     * Words that would give away a hidden second wallet. They must not appear in a string literal that names a file, a
     * DataStore, preferences or a Keystore alias (class and doc names are fine; the neutral names are `w2` and `_2`).
     */
    val REVEALING_NAME = Regex("""(?i)"[^"]*(decoy|duress|fake)[^"]*"""")

    /** A line that names something stored on the device. */
    val STORAGE_NAMING = Regex("""(?i)\bFile\(|alias|datastore|storeName|preferences|keystore|\.enc\b|\.slot\b""")

    /**
     * Whether a file is in a source set that can reach users: `src/main`, `src/release` or any flavour. Only test sets
     * (`test…`, `androidTest…`) and `debug` never ship.
     */
    fun isShippedSource(path: String): Boolean {
        val set = SOURCE_SET.find(path)?.groupValues?.get(1) ?: return false
        return set != "debug" && !set.startsWith("test") && !set.startsWith("androidTest")
    }

    private val SOURCE_SET = Regex("""(?:^|/)src/([^/]+)/""")

    /** Kotlin and Groovy build scripts alike: both can add code to the app. */
    fun isBuildScript(name: String): Boolean = name.endsWith(".gradle.kts") || name.endsWith(".gradle")

    /** A dependency on an archive by its path, in either quoting style. */
    val FILE_DEPENDENCY = Regex("""files?\(\s*["']([^"']+\.(?:aar|jar))["']\s*\)""")

    /**
     * Whether a `dependencies` block of [script] takes a whole folder (`fileTree`): whatever lands there would ship
     * without anyone having named it. Outside that block `fileTree` only lists files for a task.
     */
    fun hasFileTreeDependency(script: String): Boolean {
        val code = script.lineSequence().filterNot(::isComment).joinToString("\n")
        return DEPENDENCIES_BLOCK.findAll(code).any { block ->
            var depth = 1
            var end = block.range.last + 1
            while (end < code.length && depth > 0) {
                if (code[end] == '{') depth++ else if (code[end] == '}') depth--
                end++
            }
            "fileTree" in code.substring(block.range.last + 1, end)
        }
    }

    private val DEPENDENCIES_BLOCK = Regex("""\bdependencies\s*\{""")

    fun isComment(line: String): Boolean = line.trim().let { it.startsWith("//") || it.startsWith("*") || it.startsWith("/*") }

    /** Lines of [file] that match [pattern], not counting comments. */
    fun hits(file: Repo.SourceFile, pattern: Regex, problem: String): List<Finding> =
        file.lines.mapIndexedNotNull { index, line ->
            if (!isComment(line) && PUBLIC_TEST_PHRASES.none { it in line } && pattern.containsMatchIn(line)) Finding("${file.path}:${index + 1}", "$problem: ${line.trim().take(100)}") else null
        }
}
