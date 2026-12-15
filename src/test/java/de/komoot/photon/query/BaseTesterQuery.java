package de.komoot.photon.query;

import de.komoot.photon.ESBaseTester;
import de.komoot.photon.PhotonDoc;
import de.komoot.photon.config.ApiServerConfig;
import de.komoot.photon.searcher.PhotonResult;

import java.util.Collections;
import java.util.List;

public class BaseTesterQuery extends ESBaseTester {
    private int testDocId = 10000;

    protected List<PhotonResult> search(SimpleSearchRequest request) {
        return Collections.unmodifiableList(
                getServer().createSearchHandler(new ApiServerConfig(), getProperties(), null).search(request));
    }

    protected List<PhotonResult> reverse(ReverseRequest request) {
        return Collections.unmodifiableList(
                getServer().createReverseHandler(1).search(request));
    }

    protected List<PhotonResult> search(String query) {
        final var request = new SimpleSearchRequest();
        request.setQuery(query);

        return search(request);
    }

    protected List<PhotonResult> search(String query, String lang) {
        final var request = new SimpleSearchRequest();
        request.setQuery(query);
        if (lang != null) {
            request.setLanguage(lang);
        }

        return search(request);
    }

    protected PhotonDoc testDoc() {
        ++testDocId;
        return new PhotonDoc()
                .placeId(Integer.toString(testDocId)).osmType("N").osmId(testDocId).tagKey("place").tagValue("city");
    }

    protected PhotonDoc createDoc(String... names) {
        return testDoc().names(makeDocNames(names));
    }
}
