package com.huabi.lens

import android.os.SystemClock
import com.huabi.lens.capture.CapturedFrame
import com.huabi.lens.ocr.DeviceFrameReader
import com.huabi.lens.ocr.ReaderAttribution
import com.huabi.lens.ocr.ReaderTranslations
import com.huabi.lens.ui.TextBox

/**
 * [LivePresenter] for live TRANSLATION: regions become color-sampled
 * translation boxes (skeleton first, cached translations and a reader's that
 * arrived with the OCR instantly, a reader's later ones as they arrive while
 * a box the cache could not fill waits for them, the rest machine-translated
 * in-cycle). Anchors ARE the display boxes. Panel
 * emission mirrors the pinhole tier's: full displayed state, only while the
 * in-app panel is actually visible.
 */
class TranslationPresenter(
    private val service: CaptureService,
    private val displayId: Int,
) : LivePresenter {

    override val flavor: OverlayFlavor = OverlayFlavor.TRANSLATION
    override val rendersOverlays: Boolean = true

    /** Source texts whose translation recently failed blank. They are not
     *  retried while the entry is in the future (a failed group left as
     *  original game art rather than a skeleton that re-flashes every cycle)
     *  and are retried once the cooldown passes. Keyed by source text so a
     *  changed line retries at once; cleared when the language pair changes. */
    private val retryAfterMs = HashMap<String, Long>()
    private var pairStamp: String? = null

    override suspend fun present(
        work: List<ScanlineReconciler.Region>,
        frame: CapturedFrame,
        cropLeft: Int,
        cropTop: Int,
        onPartial: suspend (List<TextBox>) -> Unit,
        reader: ReaderTranslations?,
    ): List<TextBox> {
        val now = SystemClock.uptimeMillis()
        val prefs = Prefs(service)
        val stamp = "${prefs.sourceLangId.name}>${prefs.targetLang}"
        if (stamp != pairStamp) {
            pairStamp = stamp
            retryAfterMs.clear()
        }
        // Nothing to translate in a punctuation/symbol/number-only row: leave
        // it as the game drew it (no skeleton, no covering patch). Recently
        // failed lines wait for their cooldown, also without a skeleton.
        val active = work.indices.filter { i ->
            val text = work[i].text
            OverlayToolkit.isTranslatableSource(text) &&
                (retryAfterMs[text] ?: 0L) <= now
        }
        if (active.isEmpty()) return emptyList()
        val regions = active.map { work[it] }
        val texts = regions.map { it.text }
        val placeholders = OverlayToolkit.buildPlaceholderBoxes(
            texts,
            regions.map { it.bounds },
            regions.map { it.lineCount },
            frame.bitmap, cropLeft, cropTop,
            regions.map { it.orientation },
            regions.map { it.alignment },
            regions.map { ReadingArbiter.scoreOf(it.group) },
            regions.map { Triple(it.angleDeg, it.orientedWidth, it.orientedHeight) },
            drawBounds = regions.map { it.group?.drawBounds ?: it.bounds },
        )
        // What arrived with the OCR wins over a cache entry
        // (translationsAtOnce): it is the fresher one.
        val partial = placeholders.filledFrom(service.translationsAtOnce(texts, reader))
        // What arrived with the OCR, the cache fills and the skeletons render
        // immediately, before any wait: the reader's later translations and
        // MT fill in place after. A cycle with no skeleton renders here too;
        // the cycle's final render of the same boxes is then a no-op in the
        // overlay view. A translation that already equals its source is not
        // painted at all (the anchor is still returned below so the
        // reconciler keeps it instead of re-translating every cycle, and
        // [displayBoxesFor] filters it back out of the display).
        onPartial(partial.filterNot { OverlayToolkit.isRedundantTranslationBox(it) })
        // A cycle whose boxes the cache and the OCR's translations filled
        // entirely is final and waits for nothing, reader or not: the cache
        // already answers every box the reader could still name. Otherwise
        // translatePlaceholders waits for the reader only while a box the
        // cache has no entry for can still take one, and while it waits the
        // reader's translations replace cache fills too.
        if (partial.none { it.translatedText.isEmpty() }) {
            markBlankFailed(placeholders, partial, now)
            return partial.filter { it.translatedText.isNotBlank() }
        }
        val translated = OverlayToolkit.translatePlaceholders(
            service, placeholders, texts, reader, shown = partial,
            onProgress = { boxes ->
                onPartial(boxes.filterNot { OverlayToolkit.isRedundantTranslationBox(it) })
            },
        )
        markBlankFailed(placeholders, translated, now)
        return translated.filter { it.translatedText.isNotBlank() }
    }

    /** Record a blank final translation's source text as failed now, so the
     *  next cycle neither paints a skeleton nor re-asks until the cooldown.
     *  [finalBoxes] is index-aligned with [placeholders] (as
     *  [OverlayToolkit.translatePlaceholders] returns). Identity translations
     *  are non-blank and stay as anchors, hidden only at display time. */
    private fun markBlankFailed(placeholders: List<TextBox>, finalBoxes: List<TextBox>, now: Long) {
        if (finalBoxes.size != placeholders.size) {
            // Defensive fallback: mark every placeholder with no non-blank
            // counterpart by source text if the lengths ever diverge.
            val done = finalBoxes.filter { it.translatedText.isNotBlank() }.map { it.sourceText }.toSet()
            for (p in placeholders) if (p.sourceText !in done) {
                retryAfterMs[p.sourceText] = now + FAILED_RETRY_COOLDOWN_MS
            }
            return
        }
        for (i in placeholders.indices) {
            if (finalBoxes[i].translatedText.isBlank()) {
                retryAfterMs[placeholders[i].sourceText] = now + FAILED_RETRY_COOLDOWN_MS
            }
        }
    }

    /** A finished box whose translation adds nothing over the source stays
     *  hidden so the original art shows untouched. Pending skeletons (blank
     *  translation) and normal translations are displayed. */
    override fun displayBoxesFor(anchor: TextBox): List<TextBox> =
        if (OverlayToolkit.isRedundantTranslationBox(anchor)) emptyList() else listOf(anchor)

    private companion object {
        /** How long a blank (failed) translation stays suppressed before a
         *  changed screen or the live loop retries it. */
        const val FAILED_RETRY_COOLDOWN_MS = 4_000L
    }

    /** Full displayed state to the in-app panel — same shape as the pinhole
     *  tier's panel sync, gated HERE on the panel actually being visible;
     *  the service then drops a delivery identical to what the panel shows
     *  (every mutated cycle offers, and a reposition-only cycle is a
     *  mutation with unchanged text; [PanelEmissionDedup]). The screenshot
     *  write only runs past both: single-screen mode (the default) never
     *  pays it, and neither does a cycle that changes nothing the panel
     *  shows. */
    override suspend fun emitApplied(
        anchors: List<TextBox>,
        ocrResult: OcrManager.OcrResult?,
        frameIncludesSystemUi: Boolean,
        frameIncludesOwnOverlays: Boolean,
        screenshotPath: () -> String?,
        attribution: ReaderAttribution?,
    ) {
        if (!service.appPanelVisible()) return
        service.emitPanelResult(
            displayId,
            OverlayToolkit.panelTexts(OverlayToolkit.panelReadingOrder(anchors, ocrResult)),
            screenshotPath,
            ocrProvenance = ocrResult?.let {
                service.panelOcrProvenance(
                    attribution ?: DeviceFrameReader.attributionOf(it, service),
                    displayId, frameIncludesSystemUi, frameIncludesOwnOverlays,
                )
            },
            backendDisplayName = OverlayToolkit.panelBackendLabel(anchors),
        )
    }

    override fun emitNoText(attribution: ReaderAttribution?) {
        service.handleNoTextDetected(displayId, attribution)
    }
}
