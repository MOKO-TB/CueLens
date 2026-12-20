package com.cuelens.app.feedback

/**
 * 导出前脱敏：对自由文本（补充建议、场景等）做匿名化处理。
 *
 * 处理项：本机路径（Windows / Android / Unix）、链接与 URI、邮箱、手机号 / 座机、疑似校名，以及调用方传入的敏感词。
 * 已知限制：无法可靠识别普通人名，导出前请用户自行复核（在面板与报告中均有提示）。
 */
object FeedbackSanitizer {
    const val PATH_MASK = "<路径>"
    const val LINK_MASK = "<链接>"
    const val EMAIL_MASK = "<邮箱>"
    const val PHONE_MASK = "<手机号>"
    const val SCHOOL_MASK = "<校名>"
    const val BLOCKED_TERM_MASK = "***"

    private val urlPattern = Regex("""\bhttps?://\S+""", RegexOption.IGNORE_CASE)
    private val uriPattern = Regex("""\b(?:content|file|ftp)://\S+""", RegexOption.IGNORE_CASE)
    private val windowsPathPattern = Regex("""[A-Za-z]:[\\/][^\s"'<>|]*""")
    private val unixPathPattern = Regex(
        """(?<![\w<])/+(?:storage|sdcard|data|mnt|home|Users|var|tmp|private|Documents|Download|DCIM)/[^\s"'<>|]*""",
        RegexOption.IGNORE_CASE
    )
    private val emailPattern = Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}""")
    private val mobilePattern = Regex("""(?<!\d)1[3-9]\d{9}(?!\d)""")
    private val landlinePattern = Regex("""(?<!\d)0\d{2,3}-\d{7,8}(?!\d)""")
    private val schoolPattern = Regex("""[\u4e00-\u9fa5]{2,12}(?:大学|学院|中学|小学|附中|高级中学|实验学校|职业技术学院)""")

    /** 脱敏后的文本；[extraBlockedTerms] 中的词将被整词替换为 [BLOCKED_TERM_MASK]。 */
    fun sanitize(raw: String, extraBlockedTerms: Collection<String> = emptyList()): String {
        var text = raw.trim()
        extraBlockedTerms
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .forEach { term -> text = text.replace(term, BLOCKED_TERM_MASK, ignoreCase = true) }
        text = urlPattern.replace(text, LINK_MASK)
        text = uriPattern.replace(text, LINK_MASK)
        text = windowsPathPattern.replace(text, PATH_MASK)
        text = unixPathPattern.replace(text, PATH_MASK)
        text = emailPattern.replace(text, EMAIL_MASK)
        text = mobilePattern.replace(text, PHONE_MASK)
        text = landlinePattern.replace(text, PHONE_MASK)
        text = schoolPattern.replace(text, SCHOOL_MASK)
        return text
    }

    /** 文本中是否含有会被脱敏的特征（用于在面板中提示用户）。 */
    fun containsSensitivePattern(text: String): Boolean = sanitize(text) != text.trim()

    /** 文本是否仍含有疑似本机路径（脱敏后的二次校验，用于单测与导出前兜底）。 */
    fun looksLikePath(text: String): Boolean =
        windowsPathPattern.containsMatchIn(text) || unixPathPattern.containsMatchIn(text)
}
