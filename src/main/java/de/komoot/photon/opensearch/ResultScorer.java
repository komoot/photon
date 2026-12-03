package de.komoot.photon.opensearch;

import org.jspecify.annotations.NullMarked;
import org.opensearch.client.opensearch.core.search.SearchResult;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

@NullMarked
public class ResultScorer {
    private double maxScore = 10.0;

    public static List<OpenSearchResult> makeHitList(SearchResult<OpenSearchResult> results) {
        var out = new ArrayList<OpenSearchResult>();
        for (var hit: results.hits().hits()) {
            var result = hit.source();
            if (result != null) {
                result.setOpensearchScore(hit.score());
                out.add(result);
            }
        }

        return out;
    }

    static public void adjustByNormalizedOpenSearchScore(List<OpenSearchResult> results) {
        results.sort(Comparator.comparingDouble(OpenSearchResult::getOpensearchScore).reversed());

        var scorer = new ResultScorer();
        for (var r : results) {
            scorer.normalizeScore(r);
        }
    }

     private void normalizeScore(OpenSearchResult result) {
        var osScore = result.getOpensearchScore();

        double diff = 0.0;
        if (osScore >= maxScore) {
            maxScore = osScore;
            diff = 1.0;
        } else if (maxScore < 20) {
            diff = osScore / maxScore;
        } else if (osScore > maxScore - 20) {
            diff = (osScore - maxScore + 20) / 20;
        }

        result.adjustScore(diff, "normalized score");
     }
}
