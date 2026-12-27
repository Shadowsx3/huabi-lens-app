package com.huabi.lens.reader.analysis

/**
 * Compact, deterministic text and Markdown summaries of reader analytics for
 * book cards, the book insights sheet and the i+1 panel. No Android types, no
 * localization resources: the UI may show these strings directly or feed the
 * progress callbacks into a progress bar via [progress] / [iPlusOneProgress].
 */
object ReadingInsightsFormatter {

    /** One-line progress text for [AnalysisProgress] callbacks. */
    fun progress(progress: AnalysisProgress): String = when (progress.phase) {
        AnalysisPhase.STARTING -> "Analyzing ${progress.pagesTotal} pages..."
        AnalysisPhase.PAGE ->
            "Analyzing page ${progress.pagesDone} of ${progress.pagesTotal}: " +
                "${progress.contentTokens} words, ${progress.uniqueWords} unique"
        AnalysisPhase.COMPLETE ->
            "Analysis complete: ${progress.contentTokens} words, ${progress.uniqueWords} unique " +
                "across ${progress.pagesTotal} pages"
    }

    /** One-line progress text for [IPlusOneProgress] callbacks. */
    fun iPlusOneProgress(progress: IPlusOneProgress): String =
        "Scanned ${progress.itemsDone} of ${progress.itemsTotal}: ${progress.candidatesFound} i+1 candidates"

    /**
     * Markdown summary with a stats block, top frequent words table, pre-teach
     * list (when [plan] is supplied) and i+1 sentence picks.
     */
    fun markdown(
        report: BookVocabularyReport,
        plan: BookPrepPlan? = null,
        candidates: List<IPlusOneCandidate> = emptyList(),
        maxWords: Int = 10,
    ): String {
        val limit = maxWords.coerceAtLeast(0)
        val sb = StringBuilder()
        val title = report.title.trim()
        sb.append("## Reading insights")
        if (title.isNotEmpty()) sb.append(": ").append(title)
        sb.append("\n\n")

        sb.append("- Pages scanned: ").append(report.pagesScanned)
            .append(" (pages with words: ").append(report.pagesAnalyzed).append(")\n")
        sb.append("- Content words: ").append(report.contentTokens)
            .append(" tokens, ").append(report.uniqueWords).append(" unique\n")
        sb.append("- Vocabulary states: ").append(report.knownCount).append(" known, ")
            .append(report.learningCount).append(" learning, ")
            .append(report.reviewingCount).append(" reviewing, ")
            .append(report.newCount).append(" new, ")
            .append(report.ignoredCount).append(" ignored\n")
        sb.append("- Familiar-word coverage: ").append(AnalysisText.format1(report.coveragePercent)).append("%")
            .append(" (threshold ").append(AnalysisText.format1(report.threshold)).append("%: ")
            .append(if (report.passesThreshold) "passed" else "not yet").append(")\n")
        sb.append("- Assisted coverage (familiar plus learning/reviewing): ")
            .append(AnalysisText.format1(report.assistedCoveragePercent)).append("%\n")
        sb.append("- Level estimate: ").append(report.levelEstimateLabel).append("\n")
        sb.append("- Estimated reading time: ").append(report.estimatedReadingMinutes).append(" min\n")
        if (plan != null) {
            sb.append("- Readiness: ").append(plan.readinessLabel).append("\n")
            sb.append("- Comprehension: ").append(plan.comprehension.label).append(". ")
                .append(plan.comprehension.detail).append("\n")
        }
        sb.append("\n")

        sb.append("### Top frequent words\n\n")
        val allWords = report.frequentWords
        val words = allWords.take(limit)
        if (allWords.isEmpty()) {
            sb.append("No content words found.\n")
        } else {
            sb.append("| Word | Reading | Count | Share | Status | First page |\n")
            sb.append("| --- | --- | --- | --- | --- | --- |\n")
            for (w in words) {
                sb.append("| ").append(mdCell(w.word))
                    .append(" | ").append(mdCell(w.reading))
                    .append(" | ").append(w.count)
                    .append(" | ").append(AnalysisText.format1(w.sharePercent)).append("%")
                    .append(" | ").append(w.status.name)
                    .append(" | ").append(if (w.firstPage >= 0) (w.firstPage + 1).toString() else "")
                    .append(" |\n")
            }
        }
        sb.append("\n")

        if (plan != null) {
            sb.append("### Pre-teach list\n\n")
            val allItems = plan.preTeach
            val items = allItems.take(limit)
            if (allItems.isEmpty()) {
                sb.append("No unknown words to pre-teach.\n")
            } else {
                items.forEachIndexed { index, item ->
                    sb.append(index + 1).append(". **").append(mdInline(item.word)).append("**")
                    if (item.reading.isNotEmpty()) sb.append(" (").append(mdInline(item.reading)).append(")")
                    sb.append(" - ").append(item.count).append("x, ")
                        .append(AnalysisText.format1(item.sharePercent)).append("%, ")
                        .append(item.status.name)
                    if (item.firstPage >= 0) sb.append(", first page ").append(item.firstPage + 1)
                    sb.append("\n")
                    for (sample in item.sampleSentences().take(2)) {
                        sb.append("   - ").append(mdInline(sample)).append("\n")
                    }
                }
            }
            sb.append("\n")
        }

        if (candidates.isNotEmpty()) {
            sb.append("### i+1 sentence picks\n\n")
            for (candidate in candidates.take(limit.coerceAtLeast(1))) {
                sb.append("- ").append(mdInline(candidate.sentence))
                val origin = originLabel(candidate.sourceId, candidate.page)
                if (origin.isNotEmpty()) sb.append(" (").append(origin).append(")")
                if (candidate.unknownWords.isNotEmpty()) {
                    sb.append(" - target: ").append(mdInline(candidate.unknownWords.joinToString(", ")))
                }
                sb.append(" - score ").append(AnalysisText.format1(candidate.score)).append("\n")
            }
            sb.append("\n")
        }
        return sb.toString().trimEnd()
    }

    /** Plain-text version of [markdown] for share sheets and logs. */
    fun text(
        report: BookVocabularyReport,
        plan: BookPrepPlan? = null,
        candidates: List<IPlusOneCandidate> = emptyList(),
        maxWords: Int = 10,
    ): String {
        val limit = maxWords.coerceAtLeast(0)
        val sb = StringBuilder()
        val title = report.title.trim()
        sb.append("Reading insights")
        if (title.isNotEmpty()) sb.append(": ").append(title)
        sb.append("\n")
        sb.append("Pages: ").append(report.pagesScanned).append(" (with words: ").append(report.pagesAnalyzed).append(")\n")
        sb.append("Words: ").append(report.contentTokens).append(" tokens, ").append(report.uniqueWords).append(" unique\n")
        sb.append("States: ").append(report.knownCount).append(" known, ")
            .append(report.learningCount).append(" learning, ")
            .append(report.reviewingCount).append(" reviewing, ")
            .append(report.newCount).append(" new, ")
            .append(report.ignoredCount).append(" ignored\n")
        sb.append("Coverage: ").append(AnalysisText.format1(report.coveragePercent)).append("% (threshold ")
            .append(AnalysisText.format1(report.threshold)).append("%, ")
            .append(if (report.passesThreshold) "passed" else "not yet").append(")\n")
        sb.append("Level estimate: ").append(report.levelEstimateLabel).append("\n")
        sb.append("Reading time: ").append(report.estimatedReadingMinutes).append(" min\n")
        if (plan != null) {
            sb.append("Readiness: ").append(plan.readinessLabel).append("\n")
        }

        val words = report.frequentWords.take(limit)
        if (words.isNotEmpty()) {
            sb.append("Top words:\n")
            words.forEachIndexed { index, w ->
                sb.append("  ").append(index + 1).append(". ").append(w.word)
                if (w.reading.isNotEmpty()) sb.append(" (").append(w.reading).append(")")
                sb.append(" x").append(w.count)
                    .append(", ").append(AnalysisText.format1(w.sharePercent)).append("%, ")
                    .append(w.status.name).append("\n")
            }
        }
        if (plan != null && plan.preTeach.isNotEmpty()) {
            sb.append("Pre-teach:\n")
            plan.preTeach.take(limit).forEachIndexed { index, item ->
                sb.append("  ").append(index + 1).append(". ").append(item.word)
                if (item.reading.isNotEmpty()) sb.append(" (").append(item.reading).append(")")
                sb.append(" x").append(item.count)
                    .append(", ").append(AnalysisText.format1(item.sharePercent)).append("%, ")
                    .append(item.status.name).append("\n")
                val sample = item.sampleSentences().firstOrNull()
                if (sample != null) sb.append("     ").append(sample).append("\n")
            }
        }
        if (candidates.isNotEmpty()) {
            sb.append("i+1 picks:\n")
            for (candidate in candidates.take(limit.coerceAtLeast(1))) {
                sb.append("  - ").append(candidate.sentence)
                val origin = originLabel(candidate.sourceId, candidate.page)
                if (origin.isNotEmpty()) sb.append(" (").append(origin).append(")")
                if (candidate.unknownWords.isNotEmpty()) {
                    sb.append(" [").append(candidate.unknownWords.joinToString(", ")).append("]")
                }
                sb.append("\n")
            }
        }
        return sb.toString().trimEnd()
    }

    private fun originLabel(sourceId: String, page: Int): String {
        val parts = ArrayList<String>(2)
        if (sourceId.isNotBlank()) parts.add(sourceId.trim())
        if (page >= 0) parts.add("page ${page + 1}")
        return parts.joinToString(", ")
    }

    private fun mdCell(raw: String): String =
        raw.replace("|", "\\|").replace("\n", " ").replace("\r", " ").trim()

    private fun mdInline(raw: String): String =
        raw.replace("\n", " ").replace("\r", " ").trim()
}
