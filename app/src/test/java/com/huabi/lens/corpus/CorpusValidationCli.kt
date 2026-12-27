package com.huabi.lens.corpus

import org.junit.runner.JUnitCore
import org.junit.runner.Request
import kotlin.system.exitProcess

/**
 * Thin CLI entry point for the full corpus validation report. It runs
 * [CorpusFullReportTest] through JUnit (needed for the Robolectric-provided
 * Android Context/assets/SQLite and the production HuabiNative library).
 */
object CorpusValidationCli {
    @JvmStatic
    fun main(args: Array<String>) {
        val core = JUnitCore()
        val result = core.run(Request.method(CorpusFullReportTest::class.java, "runFullValidationAndWriteReport"))
        println("CorpusValidationCli: run=${result.runCount} failures=${result.failureCount} timeMs=${result.runTime}")
        for (f in result.failures) {
            println("FAILURE: ${f.description}")
            println(f.trace)
        }
        exitProcess(if (result.wasSuccessful()) 0 else 1)
    }
}
