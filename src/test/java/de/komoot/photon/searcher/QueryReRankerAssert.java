package de.komoot.photon.searcher;

import org.assertj.core.api.AbstractAssert;
import org.assertj.core.api.DoubleAssert;

import java.util.Arrays;

public class QueryReRankerAssert extends AbstractAssert<QueryReRankerAssert, QueryReranker> {
    public QueryReRankerAssert(QueryReranker actual) {
        super(actual, QueryReRankerAssert.class);
    }

    public static QueryReRankerAssert assertThat(QueryReranker reranker) {
        return new QueryReRankerAssert(reranker);
    }

    public void ranksResultsInOrder(String query, String language, PhotonResult... results) {
        isNotNull();

        Arrays.stream(results).forEach(actual().forQuery(query, language));

        Double prevScore = null;
        for (int i = 0; i < results.length; ++i) {
                double newScore = results[i].getScore();
                if (prevScore != null && newScore >= prevScore) {
                    failWithMessage("Result %s unexpectedly has larger score (%s) than result %s (%s)",
                            i, newScore, i - 1, prevScore);
                }
                prevScore = newScore;
        }
    }

    public DoubleAssert resultScore(String query, String language, PhotonResult result) {
        isNotNull();

        actual.forQuery(query, language).accept(result);

        return new DoubleAssert(result.getScore());
    }
}
