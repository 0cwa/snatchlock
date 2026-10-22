package net.yanmaani.snatchlock.core

// Canonical feature keys per SPEC-v1.1 §D.2 (33).
object FeatureKeys {
    val WINDOW = listOf(
        "max", "RMS", "rangeNorm", "meanY", "meanZ",
        "meanJerk", "maxJerk", "PCA2var", "Q44", "Q75",
        "Q94", "qRatio94", "qRatio75", "arc"
    )
    val PRE get() = WINDOW.map { "PRE.$it" }
    val POST get() = WINDOW.map { "POST.$it" }
    val MISC = listOf("DIFF.dRMS", "peakBucket", "peakMaxFirstDeriv", "peakMinSecondDeriv", "peakMaxSecondDeriv")
    val ALL get() = PRE + POST + MISC
}
