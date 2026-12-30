/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.rag

import org.apache.lucene.analysis.Analyzer
import org.apache.lucene.analysis.LowerCaseFilter
import org.apache.lucene.analysis.TokenStream
import org.apache.lucene.analysis.miscellaneous.WordDelimiterGraphFilter
import org.apache.lucene.analysis.standard.StandardTokenizer

/**
 * Splits `camelCase`/`snake_case`/`kebab-case` identifiers into subwords (plus the original
 * combined form), so a query for "consumer" matches a document containing only
 * `KafkaConsumerGroupFactory`. [StandardAnalyzer] alone cannot do this.
 *
 * Applied uniformly to every indexed field — prose tokenizes fine
 * under [WordDelimiterGraphFilter] + [LowerCaseFilter], degrading gracefully to roughly
 * `StandardAnalyzer` + lowercase behavior, so one analyzer suffices instead of a
 * `PerFieldAnalyzerWrapper`.
 */
class CodeAwareAnalyzer : Analyzer() {
    override fun createComponents(fieldName: String): TokenStreamComponents {
        val tokenizer = StandardTokenizer()
        var stream: TokenStream = tokenizer
        stream = WordDelimiterGraphFilter(
            stream,
            WordDelimiterGraphFilter.GENERATE_WORD_PARTS or
                WordDelimiterGraphFilter.GENERATE_NUMBER_PARTS or
                WordDelimiterGraphFilter.CATENATE_WORDS or // "Kafka"+"Consumer" -> also "kafkaconsumer"
                WordDelimiterGraphFilter.PRESERVE_ORIGINAL or // keep "KafkaConsumerGroupFactory" as one token too
                WordDelimiterGraphFilter.SPLIT_ON_CASE_CHANGE or
                WordDelimiterGraphFilter.SPLIT_ON_NUMERICS,
            null,
        )
        stream = LowerCaseFilter(stream)
        return TokenStreamComponents(tokenizer, stream)
    }
}
