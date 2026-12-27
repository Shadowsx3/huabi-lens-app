package com.huabi.lens.grammar

/** One example sentence attached to a core concept. */
data class CoreConceptExample(
    val ja: String,
    val reading: String,
    val en: String,
)

/**
 * One Cure-Dolly-style core idea about how Japanese fits together, used as a
 * perspective layer above the individual grammar points: the verb-and-particle
 * frame, hidden が, は as topic, the copula, て-form as connector, clauses
 * before nouns, aspect, voice and so on. Wording is original to Huabi Lens.
 */
data class CoreConcept(
    val id: String,
    val title: String,
    val summary: String,
    val body: String,
    val examples: List<CoreConceptExample>,
    val relatedPointIds: List<String>,
    val relatedPatterns: List<String>,
    val tags: List<String>,
)
