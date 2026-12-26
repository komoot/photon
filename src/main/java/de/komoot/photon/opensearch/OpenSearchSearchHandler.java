package de.komoot.photon.opensearch;

import de.komoot.photon.ConfigSynonyms;
import de.komoot.photon.query.SimpleSearchRequest;
import de.komoot.photon.searcher.PhotonResult;
import de.komoot.photon.searcher.QueryReranker;
import de.komoot.photon.searcher.SearchHandler;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.opensearch.client.opensearch.OpenSearchClient;
import org.opensearch.client.opensearch._types.SearchType;
import org.opensearch.client.opensearch._types.query_dsl.Query;
import org.opensearch.client.opensearch.core.SearchResponse;

import java.io.IOException;
import java.util.Comparator;
import java.util.List;

@NullMarked
public class OpenSearchSearchHandler implements SearchHandler<SimpleSearchRequest> {
    private static final float IMPORTANCE_FACTOR = 30f;
    private static final double NEG_DECAY_FACTOR = Math.log(0.5);
    private final OpenSearchClient client;
    private final String queryTimeout;
    private final QueryReranker queryReranker;

    public OpenSearchSearchHandler(OpenSearchClient client, int queryTimeout, String defaultLanguage,
                                   List<String> rerankNormRules, @Nullable ConfigSynonyms synonyms) {
        this.client = client;
        this.queryTimeout = queryTimeout + "s";
        this.queryReranker = new QueryReranker(defaultLanguage, rerankNormRules, synonyms);
    }

    @Override
    public List<? extends PhotonResult> search(SimpleSearchRequest request) {
        // Return more result candidates than results requested,
        // will be reranked and filtered later.
        final int extLimit = (int) Math.round(Math.max(6, request.getLimit()) * 1.5);

        var results = sendQuery(buildQuery(request, false), extLimit);

        var total = results.hits().total();
        // Without query text, lenient mode would repeat the same category search.
        boolean retry = request.getQuery() != null || results.timedOut() || results.shards().failed() > 0;
        if (total == null || (total.value() == 0 && retry)) {
            results = sendQuery(buildQuery(request, true), extLimit);
        }

        var candidates = ResultScorer.makeHitList(results);

        if (candidates.size() > 1) {
            for (var r : candidates) {
                r.adjustScoreByImportance(IMPORTANCE_FACTOR * request.getImportanceWeight());
            }

            if (request.hasLocationBias()) {
                double decay = NEG_DECAY_FACTOR / request.getDecayRadiusForBias();
                for (var r : candidates) {
                    assert request.getLocationForBias() != null;
                    r.adjustScoreByLocationBias(
                            request.getLocationForBias(),
                            IMPORTANCE_FACTOR,
                            1 - request.getImportanceWeight(),
                            request.getRadiusForBias(),
                            decay
                    );
                }
            }

            if (request.getQuery() != null) {
                candidates.forEach(queryReranker.forQuery(request.getQuery(), request.getLanguage()));
            }

            ResultScorer.adjustByNormalizedOpenSearchScore(candidates);
            candidates.sort(Comparator.comparingDouble(PhotonResult::getScore).reversed());
        }

        return candidates;
    }

    @Override
    public String dumpQuery(SimpleSearchRequest simpleSearchRequest) {
        return "{}";
    }

    private Query buildQuery(SimpleSearchRequest request, boolean lenient) {
        final var query = new SearchQueryBuilder(request.getQuery(), lenient, request.getSuggestAddresses());
        query.addCountryCodeFilter(request.getCountryCodes());
        query.addOsmTagFilter(request.getOsmTagFilters());
        query.addLayerFilter(request.getLayerFilters());
        query.addImportance(IMPORTANCE_FACTOR * request.getImportanceWeight());

        if (request.hasLocationBias()) {
            assert request.getLocationForBias() != null;
            query.addLocationBias(
                    request.getLocationForBias(),
                    IMPORTANCE_FACTOR * (1.0f - request.getImportanceWeight()),
                    request.getRadiusForBias(),
                    request.getDecayRadiusForBias());

        }

        query.includeCategories(request.getIncludeCategories());
        query.excludeCategories(request.getExcludeCategories());
        query.addBoundingBox(request.getBbox());

        return query.build();
    }

    private SearchResponse<OpenSearchResult> sendQuery(Query query, int limit) {
        try {
            return client.search(s -> s
                    .index(PhotonIndex.NAME)
                    .searchType(SearchType.QueryThenFetch)
                    .query(query)
                    .size(limit)
                    .timeout(queryTimeout), OpenSearchResult.class);
        } catch (IOException e) {
            throw new RuntimeException("IO error during search", e);
        }
    }
}
