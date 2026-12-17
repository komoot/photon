package de.komoot.photon.opensearch;

import de.komoot.photon.query.LookupRequest;
import de.komoot.photon.searcher.PhotonResult;
import de.komoot.photon.searcher.SearchHandler;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.opensearch.client.opensearch.OpenSearchClient;
import org.opensearch.client.opensearch._types.FieldValue;
import org.opensearch.client.opensearch._types.query_dsl.Query;

import java.io.IOException;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@NullMarked
public class OpenSearchLookupHandler implements SearchHandler<LookupRequest> {
    private final OpenSearchClient client;
    private final String queryTimeout;

    public OpenSearchLookupHandler(OpenSearchClient client, int queryTimeoutSec) {
        this.client = client;
        queryTimeout = queryTimeoutSec + "s";
    }

    @Override
    public List<? extends PhotonResult> search(LookupRequest request) {
        final var query = buildQuery(request);

        final List<OpenSearchResult> results;
        try {
            results = ResultScorer.makeHitList(client.search(s -> s
                    .index(PhotonIndex.NAME)
                    .query(query)
                    .size(request.getLimit())
                    .timeout(queryTimeout), OpenSearchResult.class));
        } catch (IOException e) {
            throw new RuntimeException("IO error during lookup", e);
        }

        // Return results in the order in which the IDs were requested.
        final Map<String, Integer> order = new HashMap<>();
        final var refs = request.getOsmRefs();
        for (int i = 0; i < refs.size(); i++) {
            order.put(refs.get(i).toString(), i);
        }

        results.sort(Comparator.comparingInt(r -> order.getOrDefault(
                String.valueOf(r.get(DocFields.OSM_TYPE)) + r.get(DocFields.OSM_ID),
                Integer.MAX_VALUE)));

        return results;
    }

    @Override
    public @Nullable String dumpQuery(LookupRequest request) {
        return buildQuery(request).toJsonString();
    }

    private Query buildQuery(LookupRequest request) {
        return Query.of(q -> q.bool(b -> {
            for (var ref : request.getOsmRefs()) {
                b.should(s -> s.bool(inner -> inner
                        .filter(f -> f.term(t -> t.field(DocFields.OSM_TYPE).value(FieldValue.of(ref.type()))))
                        .filter(f -> f.term(t -> t.field(DocFields.OSM_ID).value(FieldValue.of(ref.id()))))));
            }
            return b.minimumShouldMatch("1");
        }));
    }
}
