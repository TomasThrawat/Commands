package com.hyouka.commands

enum class Section(val title: String, val listCommand: String) {
    SYSTEM("System", "settings list system"),
    GLOBAL("Global", "settings list global"),
    SECURE("Secure", "settings list secure"),
    PROP("Prop", "getprop");

    fun isReadOnly(key: String) = this == PROP && key.startsWith("ro.")

    fun get(key: String) =
        if (this == PROP) "getprop ${quote(key)}" else "settings get ${name.lowercase()} ${quote(key)}"

    fun put(key: String, value: String) =
        if (this == PROP) "setprop ${quote(key)} ${quote(value)}"
        else "settings put ${name.lowercase()} ${quote(key)} ${quote(value)}"

    fun delete(key: String) =
        if (this == PROP) {
            "if command -v resetprop >/dev/null 2>&1; then resetprop -d ${quote(key)}; " +
                "else echo 'resetprop is unavailable; property deletion needs root.' >&2; exit 127; fi"
        } else "settings delete ${name.lowercase()} ${quote(key)}"
}

data class Entry(val key: String, val value: String)

fun quote(value: String) = "'" + value.replace("'", "'\\''") + "'"

private val propLine = Regex("""^\[(.+?)]: \[(.*)]$""", RegexOption.DOT_MATCHES_ALL)
private val propStart = Regex("""(?m)^(?=\[[^\]]+]: \[)""")
private val settingStart = Regex("""^[A-Za-z0-9_.:\-]+=.*""")

/** Parses `getprop` / `settings list` output, keeping multi-line values intact. */
fun parseEntries(section: Section, raw: String): List<Entry> {
    val entries = if (section == Section.PROP) {
        raw.split(propStart).mapNotNull { block ->
            propLine.find(block.trimEnd())?.let { Entry(it.groupValues[1], it.groupValues[2]) }
        }
    } else {
        val result = mutableListOf<Entry>()
        for (line in raw.trimEnd('\n').split('\n')) {
            if (settingStart.matches(line)) {
                result += Entry(line.substringBefore('='), line.substringAfter('='))
            } else if (result.isNotEmpty()) {
                val last = result.removeAt(result.lastIndex)
                result += last.copy(value = last.value + "\n" + line)
            }
        }
        result
    }
    return entries.sortedBy { it.key }
}

private val dangerous = Regex(
    """(^|[;&|\n(]\s*)(rm|rmdir|dd|mkfs\S*|reboot|shutdown|poweroff|wipe|resetprop|setprop)\b""" +
        """|\b(settings\s+(delete|reset)|pm\s+(uninstall|clear|disable\S*)|am\s+force-stop)\b""",
    RegexOption.IGNORE_CASE,
)

fun requiresConfirmation(command: String) = dangerous.containsMatchIn(command)
