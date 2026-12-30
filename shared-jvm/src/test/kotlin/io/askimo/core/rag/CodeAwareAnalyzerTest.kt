/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.rag

import org.apache.lucene.analysis.standard.StandardAnalyzer
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute
import org.junit.jupiter.api.Test
import kotlin.test.assertTrue

class CodeAwareAnalyzerTest {

    private fun tokenize(analyzer: org.apache.lucene.analysis.Analyzer, text: String): List<String> {
        val tokens = mutableListOf<String>()
        analyzer.tokenStream("content", text).use { stream ->
            val attr = stream.addAttribute(CharTermAttribute::class.java)
            stream.reset()
            while (stream.incrementToken()) {
                tokens += attr.toString()
            }
            stream.end()
        }
        return tokens
    }

    @Test
    fun `splits a camelCase identifier into subwords and keeps the original combined form`() {
        val tokens = tokenize(CodeAwareAnalyzer(), "KafkaConsumerGroupFactory")

        assertTrue(tokens.contains("kafka"))
        assertTrue(tokens.contains("consumer"))
        assertTrue(tokens.contains("group"))
        assertTrue(tokens.contains("factory"))
        assertTrue(
            tokens.contains("kafkaconsumergroupfactory"),
            "expected PRESERVE_ORIGINAL to retain the combined form, got: $tokens",
        )
    }

    @Test
    fun `splits snake_case and kebab-case identifiers into subwords`() {
        val snakeTokens = tokenize(CodeAwareAnalyzer(), "max_retry_count")
        assertTrue(snakeTokens.containsAll(listOf("max", "retry", "count")))

        val kebabTokens = tokenize(CodeAwareAnalyzer(), "retry-policy-config")
        assertTrue(kebabTokens.containsAll(listOf("retry", "policy", "config")))
    }

    @Test
    fun `plain English prose tokenizes with reasonable overlap with StandardAnalyzer`() {
        val sentence = "The quick brown fox jumps over the lazy dog near the river bank."

        val codeAwareTokens = tokenize(CodeAwareAnalyzer(), sentence).toSet()
        val standardTokens = tokenize(StandardAnalyzer(), sentence).map { it.lowercase() }.toSet()

        // CodeAwareAnalyzer lowercases explicitly; StandardAnalyzer does not lowercase by
        // default, so we lowercase its output before comparing — both should agree on the
        // same bag of lowercase words for plain prose with no delimiters to split on.
        assertTrue(
            standardTokens.all { it in codeAwareTokens },
            "expected every StandardAnalyzer token to also appear from CodeAwareAnalyzer, " +
                "missing: ${standardTokens - codeAwareTokens}",
        )
    }
}
