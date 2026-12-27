package com.huabi.lens.dictionary.jiten

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap

/**
 * A single de-conjugation candidate produced by [JitenDeconjugator].
 *
 * @property text candidate dictionary/base form.
 * @property tags accumulated rule tags in application order (the deconjugator's
 *   internal part-of-speech / stem chain).
 * @property process non-empty rule details in application order, from the
 *   surface form toward [text].
 */
data class JitenForm(
    val text: String,
    val tags: List<String>,
    val process: List<String>,
    /** Step-by-step forms along the de-conjugation, from the looked-up
     *  surface toward [text]. Empty for the unmodified input form. */
    val chain: List<String> = emptyList(),
)

/** One rule from `assets/jiten/deconjugator.json`. */
private data class JitenRule(
    val type: String,
    val detail: String,
    val decEnd: List<String>,
    val conEnd: List<String>,
    val contextRule: String?,
    val decTag: List<String>?,
    val conTag: List<String>?,
)

/** Expanded single-ending view of a rule with multiple endings. */
private data class JitenVirtualRule(
    val decEnd: String,
    val conEnd: String,
    val decTag: String?,
    val conTag: String?,
    val detail: String,
)

/** Internal traversal state; equality/hash match the reference engine's visited set. */
private data class JitenFormState(
    val text: String,
    val originalText: String,
    val tags: List<String>,
    val seenText: Set<String>,
    val process: List<String>,
) {
    fun toPublic(): JitenForm = JitenForm(
        text = text,
        tags = Collections.unmodifiableList(ArrayList(tags)),
        process = Collections.unmodifiableList(process.filter { it.isNotEmpty() }),
        chain = Collections.unmodifiableList(ArrayList(seenText)),
    )
}

/**
 * Kotlin port of the Jiten (Apache-2.0) finite-state Japanese de-conjugation
 * engine. Rules are loaded once from `assets/jiten/deconjugator.json`; the
 * engine performs a breadth-first search over all rule applications, keeping
 * insertion order and a visited set exactly like the reference implementation.
 *
 * Input is used as-is. Callers holding katakana should normalize with
 * [katakanaToHiragana] first (the grammar helper does this automatically).
 */
class JitenDeconjugator private constructor(private val rules: List<JitenRule>) {

    /** Pre-expanded multi-ending rules, indexed by rule position (null when single-ending). */
    private val virtualRules: List<List<JitenVirtualRule>?> = rules.map { buildVirtualRules(it) }

    private val cache = ConcurrentHashMap<String, List<JitenForm>>()

    /**
     * Returns every form reachable from [text] by applying the rule set, in
     * breadth-first order. The input form itself is included first with an
     * empty process. Returns an empty list for empty input.
     */
    fun deconjugate(text: String): List<JitenForm> {
        if (text.isEmpty()) return emptyList()
        cache[text]?.let { return it }

        val processed = LinkedHashMap<JitenFormState, Unit>()
        var novel: LinkedHashSet<JitenFormState> = linkedSetOf(createInitialForm(text))

        while (novel.isNotEmpty()) {
            val newNovel = LinkedHashSet<JitenFormState>()
            for (form in novel) {
                if (shouldSkipForm(form)) continue
                for ((ruleIndex, rule) in rules.withIndex()) {
                    val newForms = applyRule(form, rule, ruleIndex) ?: continue
                    for (candidate in newForms) {
                        if (candidate !in processed && candidate !in novel && candidate !in newNovel) {
                            newNovel.add(candidate)
                        }
                    }
                }
            }
            for (form in novel) processed[form] = Unit
            novel = newNovel
        }

        val result = ArrayList<JitenForm>(processed.size)
        for (state in processed.keys) result.add(state.toPublic())
        val immutable = Collections.unmodifiableList(result)

        // Keep the cache bounded and only store reasonably sized queries/results.
        if (text.length <= 40 && immutable.size <= 400 && cache.size < 4096) {
            cache[text] = immutable
        }
        return immutable
    }

    private fun createInitialForm(text: String): JitenFormState =
        JitenFormState(text = text, originalText = text, tags = emptyList(), seenText = emptySet(), process = emptyList())

    private fun shouldSkipForm(form: JitenFormState): Boolean =
        form.text.isEmpty() ||
            form.text.length > form.originalText.length + 10 ||
            form.tags.size > form.originalText.length + 6

    private fun applyRule(form: JitenFormState, rule: JitenRule, ruleIndex: Int): List<JitenFormState>? {
        return when (rule.type) {
            "stdrule" -> stdRuleDeconjugate(form, rule, ruleIndex)
            "rewriterule" ->
                if (form.text == rule.conEnd.firstOrNull()) stdRuleDeconjugate(form, rule, ruleIndex) else null
            "onlyfinalrule" ->
                if (form.tags.isEmpty()) stdRuleDeconjugate(form, rule, ruleIndex) else null
            "neverfinalrule" ->
                if (form.tags.isNotEmpty()) stdRuleDeconjugate(form, rule, ruleIndex) else null
            "contextrule" -> contextRuleDeconjugate(form, rule, ruleIndex)
            "substitution" -> substitutionDeconjugate(form, rule)
            else -> null
        }
    }

    private fun stdRuleDeconjugate(form: JitenFormState, rule: JitenRule, ruleIndex: Int): List<JitenFormState>? {
        if (rule.detail.isEmpty() && form.tags.isEmpty()) return null

        if (rule.decEnd.size == 1) {
            val conEnd = rule.conEnd.firstOrNull() ?: return null
            val virtualRule = JitenVirtualRule(
                decEnd = rule.decEnd[0],
                conEnd = conEnd,
                decTag = rule.decTag?.let { if (it.isEmpty()) null else atOrFirst(it, 0) },
                conTag = rule.conTag?.let { if (it.isEmpty()) null else atOrFirst(it, 0) },
                detail = rule.detail,
            )
            val hit = stdRuleDeconjugateInner(form, virtualRule)
            return if (hit != null) listOf(hit) else null
        }

        if (rule.decEnd.isEmpty()) return null
        val expanded = virtualRules[ruleIndex] ?: return null
        val collection = LinkedHashSet<JitenFormState>()
        for (virtualRule in expanded) {
            val hit = stdRuleDeconjugateInner(form, virtualRule)
            if (hit != null) collection.add(hit)
        }
        return if (collection.isEmpty()) null else collection.toList()
    }

    private fun stdRuleDeconjugateInner(form: JitenFormState, rule: JitenVirtualRule): JitenFormState? {
        if (!form.text.endsWith(rule.conEnd)) return null
        if (form.tags.isNotEmpty() && form.tags.last() != rule.conTag) return null

        val prefixLength = form.text.length - rule.conEnd.length
        val newText = form.text.substring(0, prefixLength) + rule.decEnd
        if (newText == form.originalText) return null

        return createNewForm(form, newText, rule.conTag, rule.decTag, rule.detail)
    }

    private fun createNewForm(
        form: JitenFormState,
        newText: String,
        conTag: String?,
        decTag: String?,
        detail: String,
    ): JitenFormState {
        val newTags = ArrayList(form.tags)
        val newProcess = ArrayList(form.process)
        val newSeenText = LinkedHashSet(form.seenText)

        newProcess.add(detail)
        if (newTags.isEmpty() && conTag != null) newTags.add(conTag)
        if (decTag != null) newTags.add(decTag)
        if (newSeenText.isEmpty()) newSeenText.add(form.text)
        newSeenText.add(newText)

        return JitenFormState(
            text = newText,
            originalText = form.originalText,
            tags = newTags,
            seenText = newSeenText,
            process = newProcess,
        )
    }

    private fun substitutionDeconjugate(form: JitenFormState, rule: JitenRule): List<JitenFormState>? {
        if (form.process.isNotEmpty() || form.text.isEmpty()) return null

        if (rule.decEnd.size == 1) {
            val conEnd = rule.conEnd.firstOrNull() ?: return null
            val hit = substitutionInner(form, conEnd, rule.decEnd[0], rule.detail)
            return if (hit != null) listOf(hit) else null
        }
        if (rule.decEnd.isEmpty()) return null

        val collection = LinkedHashSet<JitenFormState>()
        for (i in rule.decEnd.indices) {
            val decEnd = atOrFirst(rule.decEnd, i)
            val conEnd = rule.conEnd.firstOrNull()?.let { atOrFirst(rule.conEnd, i) } ?: continue
            val hit = substitutionInner(form, conEnd, decEnd, rule.detail)
            if (hit != null) collection.add(hit)
        }
        return if (collection.isEmpty()) null else collection.toList()
    }

    private fun substitutionInner(
        form: JitenFormState,
        conEnd: String,
        decEnd: String,
        detail: String,
    ): JitenFormState? {
        val at = form.text.indexOf(conEnd)
        if (at < 0) return null
        val newText = form.text.substring(0, at) + decEnd + form.text.substring(at + conEnd.length)
        val newProcess = ArrayList(form.process).apply { add(detail) }
        val newSeenText = LinkedHashSet(form.seenText)
        if (newSeenText.isEmpty()) newSeenText.add(form.text)
        newSeenText.add(newText)
        return JitenFormState(
            text = newText,
            originalText = form.originalText,
            tags = ArrayList(form.tags),
            seenText = newSeenText,
            process = newProcess,
        )
    }

    private fun contextRuleDeconjugate(form: JitenFormState, rule: JitenRule, ruleIndex: Int): List<JitenFormState>? {
        if (rule.contextRule == "v1inftrap" && !v1InfTrapCheck(form)) return null
        if (rule.contextRule == "saspecial" && !saSpecialCheck(form, rule)) return null
        return stdRuleDeconjugate(form, rule, ruleIndex)
    }

    private fun v1InfTrapCheck(form: JitenFormState): Boolean = form.tags != listOf("stem-ren")

    private fun saSpecialCheck(form: JitenFormState, rule: JitenRule): Boolean {
        if (form.text.isEmpty()) return false
        val conEnd = rule.conEnd.firstOrNull() ?: return false
        if (!form.text.endsWith(conEnd)) return false
        val prefixLength = form.text.length - conEnd.length
        return prefixLength <= 0 || form.text[prefixLength - 1] != 'さ'
    }

    private fun buildVirtualRules(rule: JitenRule): List<JitenVirtualRule>? {
        if (rule.decEnd.size <= 1) return null
        return rule.decEnd.indices.map { i ->
            JitenVirtualRule(
                decEnd = rule.decEnd[i],
                conEnd = if (rule.conEnd.isEmpty()) "" else atOrFirst(rule.conEnd, i),
                decTag = rule.decTag?.let { if (it.isEmpty()) null else atOrFirst(it, i) },
                conTag = rule.conTag?.let { if (it.isEmpty()) null else atOrFirst(it, i) },
                detail = rule.detail,
            )
        }
    }

    private fun atOrFirst(values: List<String>, index: Int): String =
        if (index < values.size) values[index] else values[0]

    companion object {
        private const val ASSET_PATH = "jiten/deconjugator.json"

        @Volatile
        private var cachedInstance: JitenDeconjugator? = null

        /** Returns the process-wide instance, loading the rule asset once. */
        @JvmStatic
        fun instance(context: Context): JitenDeconjugator {
            cachedInstance?.let { return it }
            synchronized(this) {
                cachedInstance?.let { return it }
                val appContext = context.applicationContext ?: context
                val json = appContext.assets.open(ASSET_PATH).bufferedReader(Charsets.UTF_8).use { it.readText() }
                val created = JitenDeconjugator(parseRules(json))
                cachedInstance = created
                return created
            }
        }

        /** Convenience mirror of the top-level [katakanaToHiragana] helper. */
        @JvmStatic
        fun katakanaToHiragana(text: String): String = katakanaToHiraganaInternal(text)

        private fun parseRules(json: String): List<JitenRule> {
            val array = JSONArray(json)
            val parsed = ArrayList<JitenRule>(array.length())
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                val detail = obj.optString("detail", "")
                val conEnd = stringList(obj.opt("con_end")).map { ending ->
                    // The bundled asset writes the polite command ending as
                    // the placeholder ",*,"; its documented form is なさい.
                    if (detail == "kind request" && ending == ",*,") "なさい" else ending
                }
                parsed.add(
                    JitenRule(
                        type = obj.optString("type", ""),
                        detail = detail,
                        decEnd = stringList(obj.opt("dec_end")),
                        conEnd = conEnd,
                        contextRule = if (obj.has("contextrule") && !obj.isNull("contextrule")) obj.getString("contextrule") else null,
                        decTag = if (obj.has("dec_tag") && !obj.isNull("dec_tag")) stringList(obj.opt("dec_tag")) else null,
                        conTag = if (obj.has("con_tag") && !obj.isNull("con_tag")) stringList(obj.opt("con_tag")) else null,
                    )
                )
            }
            return parsed
        }

        private fun stringList(value: Any?): List<String> = when (value) {
            null -> emptyList()
            is String -> listOf(value)
            is JSONArray -> {
                val list = ArrayList<String>(value.length())
                for (i in 0 until value.length()) list.add(value.getString(i))
                list
            }
            is JSONObject -> emptyList()
            else -> emptyList()
        }
    }
}

/**
 * Converts katakana letters (ァ..ヶ, ヽヾ, and half-width ｱ..ﾝ with their
 * voicing marks) to the corresponding hiragana. Prolonged sound marks (ー),
 * kanji, punctuation and Latin text are preserved.
 */
fun katakanaToHiragana(text: String): String = katakanaToHiraganaInternal(text)

private fun katakanaToHiraganaInternal(text: String): String =
    com.huabi.lens.dictionary.Deinflector.katakanaToHiragana(text)
