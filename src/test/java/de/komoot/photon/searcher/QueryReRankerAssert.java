package de.komoot.photon.searcher;

import de.komoot.photon.ConfigSynonyms;
import de.komoot.photon.analyzer.config.AnalyzerConfig;
import org.assertj.core.api.AbstractAssert;

import java.util.Arrays;
import java.util.List;

public class QueryReRankerAssert extends AbstractAssert<QueryReRankerAssert, QueryReranker> {
    private static final List<String> RERANK_NORMALIZER_RULES = AnalyzerConfig.createDefault().getRerankNormalizerRules();

    public QueryReRankerAssert(QueryReranker actual) {
        super(actual, QueryReRankerAssert.class);
    }

    public static QueryReRankerAssert assertThat(String query, String language) {
        return new QueryReRankerAssert(
                new QueryReranker(query, language, "default", RERANK_NORMALIZER_RULES, null));
    }

    public static QueryReRankerAssert assertThat(String query, String language, String... synonymRules) {
        var synCfg = new ConfigSynonyms();
        synCfg.setSearchSynonyms(Arrays.stream(synonymRules).toList());
        return new QueryReRankerAssert(
                new QueryReranker(query, language, "default", RERANK_NORMALIZER_RULES, synCfg));
    }

    public QueryReRankerAssert ranksResultsInOrder(PhotonResult... results) {
        isNotNull();

        actual.rerank(Arrays.stream(results).toList());

        Double prevScore = null;
        for (int i = 0; i < results.length; ++i) {
                double newScore = results[i].getScore();
                if (prevScore != null && newScore >= prevScore) {
                    failWithMessage("Result %s unexpectedly has larger score (%s) than result %s (%s)",
                            i, newScore, i - 1, prevScore);
                }
                prevScore = newScore;
        }

        return this;
    }

    public QueryReRankerAssert scoresResultEqualTo(double score, PhotonResult result) {
        isNotNull();

        actual.rerank(List.of(result));

        if (Math.abs(result.getScore() - score) > 0.00001) {
            failWithActualExpectedAndMessage(result.getScore(), score, "Bad score");
        }

        return this;
    }
}
