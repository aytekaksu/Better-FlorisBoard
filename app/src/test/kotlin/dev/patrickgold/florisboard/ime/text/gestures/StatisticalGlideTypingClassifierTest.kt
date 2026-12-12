/*
 * Copyright (C) 2026 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 * Modified in Better FlorisBoard: license header standardized.
 */

package dev.patrickgold.florisboard.ime.text.gestures

import dev.patrickgold.florisboard.ime.core.Subtype
import dev.patrickgold.florisboard.lib.FlorisLocale
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.shouldBe
import java.text.Normalizer

class StatisticalGlideTypingClassifierTest : FunSpec({
    test("warm length pruning evaluates each gesture and repeated-key lengths") {
        val keys = listOf(
            GlideTypingKey('a'.code, 0f, 0f, 40f, 40f, "a"),
            GlideTypingKey('b'.code, 80f, 0f, 120f, 40f, "b"),
        )
        val words = arrayListOf("ab", "abababab", "aaaaaaaa")
        val pruner = StatisticalGlideTypingClassifier.Pruner(
            lengthThreshold = 8.42,
            words = words,
            keyIndex = StatisticalGlideTypingClassifier.buildKeyIndex(keys, Subtype.DEFAULT),
        )

        for ((length, expected) in listOf(
            80f to listOf("ab", "aaaaaaaa"),
            560f to listOf("abababab", "aaaaaaaa"),
        )) {
            val gesture = StatisticalGlideTypingClassifier.Gesture().apply {
                addPoint(0f, 0f)
                addPoint(length, 0f)
            }

            pruner.pruneByLength(gesture, words, keys) shouldBe expected
        }
    }

    test("multiple geometries keep only the best score for each word") {
        val candidates = mutableListOf("alpha", "beta")
        val weights = mutableListOf(1f, 3f)

        insertRankedCandidate(candidates, weights, "beta", 0.5f, limit = 3)
        insertRankedCandidate(candidates, weights, "beta", 4f, limit = 3)
        insertRankedCandidate(candidates, weights, "gamma", 2f, limit = 3)
        insertRankedCandidate(candidates, weights, "trimmed", 5f, limit = 3)

        candidates shouldBe listOf("beta", "alpha", "gamma")
        weights shouldBe listOf(0.5f, 1f, 2f)
    }

    test("accented endpoints retain every valid word in input order") {
        val accentedCodePoint = 'é'.code
        val lastCodePoint = 't'.code
        val accentedKey = GlideTypingKey(accentedCodePoint, 0f, 0f, 40f, 40f, "é")
        val lastKey = GlideTypingKey(lastCodePoint, 80f, 0f, 120f, 40f, "t")
        val keys = listOf(accentedKey, lastKey)
        val keyIndex = StatisticalGlideTypingClassifier.buildKeyIndex(keys, Subtype.DEFAULT)
        val words = listOf("ét", "éét", "éjét")
        val userGesture = StatisticalGlideTypingClassifier.Gesture().apply {
            addPoint(accentedKey.centerX, accentedKey.centerY)
            addPoint(lastKey.centerX, lastKey.centerY)
        }
        val pruner = StatisticalGlideTypingClassifier.Pruner(
            lengthThreshold = 8.42,
            words = words,
            keyIndex = keyIndex,
        )

        pruner.pruneByExtremities(userGesture, keys) shouldBe listOf("ét", "éét")
    }

    test("accented word endpoints fall back to their base keys") {
        val firstKey = GlideTypingKey('e'.code, 0f, 0f, 40f, 40f, "e")
        val lastKey = GlideTypingKey('t'.code, 80f, 0f, 120f, 40f, "t")
        val keys = listOf(firstKey, lastKey)
        val keyIndex = StatisticalGlideTypingClassifier.buildKeyIndex(keys, Subtype.DEFAULT)
        val userGesture = StatisticalGlideTypingClassifier.Gesture().apply {
            addPoint(firstKey.centerX, firstKey.centerY)
            addPoint(lastKey.centerX, lastKey.centerY)
        }
        val pruner = StatisticalGlideTypingClassifier.Pruner(
            lengthThreshold = 8.42,
            words = listOf("ét"),
            keyIndex = keyIndex,
        )

        pruner.pruneByExtremities(userGesture, keys) shouldContain "ét"
    }

    test("NFD accented words use NFC geometry without changing the candidate spelling") {
        val firstKey = GlideTypingKey('c'.code, 0f, 0f, 40f, 40f, "c")
        val middleKey = GlideTypingKey('a'.code, 40f, 0f, 80f, 40f, "a")
        val fKey = GlideTypingKey('f'.code, 40f, 0f, 80f, 40f, "f")
        val lastKey = GlideTypingKey('e'.code, 80f, 0f, 120f, 40f, "e")
        val keys = listOf(firstKey, middleKey, fKey, lastKey)
        val keyIndex = StatisticalGlideTypingClassifier.buildKeyIndex(keys, Subtype.DEFAULT)
        val nfdWord = Normalizer.normalize("café", Normalizer.Form.NFD)
        val userGesture = StatisticalGlideTypingClassifier.Gesture().apply {
            addPoint(firstKey.centerX, firstKey.centerY)
            addPoint(middleKey.centerX, middleKey.centerY)
            addPoint(lastKey.centerX, lastKey.centerY)
        }
        val pruner = StatisticalGlideTypingClassifier.Pruner(
            lengthThreshold = 8.42,
            words = listOf(nfdWord),
            keyIndex = keyIndex,
        )

        pruner.pruneByExtremities(
            userGesture,
            keys,
        ).single() shouldBe nfdWord
        StatisticalGlideTypingClassifier.Gesture
            .generateIdealGestures(nfdWord, keyIndex)
            .single()
            .getLastX() shouldBe lastKey.centerX
    }

    test("supplementary-plane letters retain full code points") {
        val firstUpper = 0x10400
        val lastUpper = 0x10401
        val firstLower = Character.toLowerCase(firstUpper)
        val lastLower = Character.toLowerCase(lastUpper)
        val firstKey = GlideTypingKey(
            firstLower,
            0f,
            0f,
            40f,
            40f,
            String(Character.toChars(firstLower)),
        )
        val lastKey = GlideTypingKey(
            lastLower,
            80f,
            0f,
            120f,
            40f,
            String(Character.toChars(lastLower)),
        )
        val keys = listOf(firstKey, lastKey)
        val keyIndex = StatisticalGlideTypingClassifier.buildKeyIndex(keys, Subtype.DEFAULT)
        val word = String(Character.toChars(firstUpper)) + String(Character.toChars(lastUpper))

        val ideal = StatisticalGlideTypingClassifier.Gesture
            .generateIdealGestures(word, keyIndex)
            .single()
        ideal.getFirstX() shouldBe firstKey.centerX
        ideal.getLastX() shouldBe lastKey.centerX

        val userGesture = StatisticalGlideTypingClassifier.Gesture().apply {
            addPoint(firstKey.centerX, firstKey.centerY)
            addPoint(lastKey.centerX, lastKey.centerY)
        }
        val pruner = StatisticalGlideTypingClassifier.Pruner(
            lengthThreshold = 8.42,
            words = listOf(word),
            keyIndex = keyIndex,
        )
        pruner.pruneByExtremities(userGesture, keys) shouldContain word
    }

    test("Greek final sigma words use the ordinary sigma key") {
        val firstKey = GlideTypingKey('α'.code, 0f, 0f, 40f, 40f, "α")
        val sigmaKey = GlideTypingKey('σ'.code, 80f, 0f, 120f, 40f, "σ")
        val keys = listOf(firstKey, sigmaKey)
        val keyIndex = StatisticalGlideTypingClassifier.buildKeyIndex(keys, Subtype.DEFAULT)
        val word = "ας"
        val userGesture = StatisticalGlideTypingClassifier.Gesture().apply {
            addPoint(firstKey.centerX, firstKey.centerY)
            addPoint(sigmaKey.centerX, sigmaKey.centerY)
        }
        val pruner = StatisticalGlideTypingClassifier.Pruner(
            lengthThreshold = 8.42,
            words = listOf(word),
            keyIndex = keyIndex,
        )

        pruner.pruneByExtremities(userGesture, keys) shouldContain word
        StatisticalGlideTypingClassifier.Gesture
            .generateIdealGestures(word, keyIndex)
            .single()
            .getLastX() shouldBe sigmaKey.centerX
    }

    test("overlapping Kurdish-style key outputs keep every valid physical-key geometry") {
        val lamKey = GlideTypingKey(1, 0f, 0f, 40f, 40f, output = "ڵ")
        val alefKey = GlideTypingKey(2, 40f, 0f, 80f, 40f, output = "ا")
        val lamAlefKey = GlideTypingKey(3, 80f, 0f, 120f, 40f, output = "ڵا")
        val wawKey = GlideTypingKey(4, 120f, 0f, 160f, 40f, output = "و")
        val keys = listOf(lamKey, alefKey, lamAlefKey, wawKey)
        val keyIndex = StatisticalGlideTypingClassifier.buildKeyIndex(keys, Subtype.DEFAULT)

        val idealEndpoints = StatisticalGlideTypingClassifier.Gesture
            .generateIdealGestures("ڵاو", keyIndex)
            .map { it.getFirstX() to it.getLastX() }
            .toSet()

        idealEndpoints shouldBe setOf(
            lamAlefKey.centerX to wawKey.centerX,
            lamKey.centerX to wawKey.centerX,
        )
        StatisticalGlideTypingClassifier.Gesture
            .generateIdealGestures("ڵـاو", keyIndex) shouldBe emptyList()
        val userGesture = StatisticalGlideTypingClassifier.Gesture().apply {
            addPoint(lamAlefKey.centerX, lamAlefKey.centerY)
            addPoint(wawKey.centerX, wawKey.centerY)
        }
        StatisticalGlideTypingClassifier.Pruner(
            lengthThreshold = 8.42,
            words = listOf("ڵاو"),
            keyIndex = keyIndex,
        ).pruneByExtremities(userGesture, keys) shouldContain "ڵاو"
    }

    test("direct letters precede a multi-letter uppercase alias without dropping its path") {
        val s = GlideTypingKey(1, 0f, 0f, 40f, 40f, "S")
        val sharpS = GlideTypingKey(2, 80f, 0f, 120f, 40f, "ß")
        val index = StatisticalGlideTypingClassifier.buildKeyIndex(listOf(sharpS, s), Subtype.DEFAULT)

        StatisticalGlideTypingClassifier.Gesture.generateIdealGestures("SS", index)
            .map { it.getFirstX() }.distinct() shouldBe listOf(s.centerX, sharpS.centerX)
    }

    test("direct Greek sigma keys outrank ambiguous synthetic uppercase aliases") {
        val alphaKey = GlideTypingKey(1, 0f, 0f, 40f, 40f, output = "α")
        val sigmaKey = GlideTypingKey(2, 40f, 0f, 80f, 40f, output = "σ")
        val finalSigmaKey = GlideTypingKey(3, 80f, 0f, 120f, 40f, output = "ς")
        val keyIndex = StatisticalGlideTypingClassifier.buildKeyIndex(
            listOf(alphaKey, sigmaKey, finalSigmaKey),
            Subtype.DEFAULT,
        )

        StatisticalGlideTypingClassifier.Gesture
            .generateIdealGestures("ας", keyIndex)
            .single()
            .getLastX() shouldBe finalSigmaKey.centerX
        StatisticalGlideTypingClassifier.Gesture
            .generateIdealGestures("ΑΣ", keyIndex)
            .single()
            .getLastX() shouldBe sigmaKey.centerX
    }

    test("unambiguous locale aliases retain Turkish dotted and dotless key identity") {
        val dottedKey = GlideTypingKey(1, 0f, 0f, 40f, 40f, output = "i")
        val dotlessKey = GlideTypingKey(2, 40f, 0f, 80f, 40f, output = "ı")
        val subtype = Subtype.DEFAULT.copy(primaryLocale = FlorisLocale.from("tr", "TR"))
        val keyIndex = StatisticalGlideTypingClassifier.buildKeyIndex(
            listOf(dottedKey, dotlessKey),
            subtype,
        )

        keyIndex.keyForCodePoint('İ'.code) shouldBe dottedKey
        keyIndex.keyForCodePoint('I'.code) shouldBe dotlessKey
    }

    test("geometry bridges punctuation but rejects unavailable letters") {
        val dKey = GlideTypingKey(1, 0f, 0f, 40f, 40f, output = "d")
        val oKey = GlideTypingKey(2, 40f, 0f, 80f, 40f, output = "o")
        val nKey = GlideTypingKey(3, 80f, 0f, 120f, 40f, output = "n")
        val tKey = GlideTypingKey(4, 120f, 0f, 160f, 40f, output = "t")
        val keyIndex = StatisticalGlideTypingClassifier.buildKeyIndex(
            listOf(dKey, oKey, nKey, tKey),
            Subtype.DEFAULT,
        )

        StatisticalGlideTypingClassifier.Gesture
            .generateIdealGestures("don't", keyIndex)
            .single()
            .getLastX() shouldBe tKey.centerX
        StatisticalGlideTypingClassifier.Gesture
            .generateIdealGestures("doжnt", keyIndex) shouldBe emptyList()
    }
})
