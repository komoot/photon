package de.komoot.photon.query;

import de.komoot.photon.PhotonDoc;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;

import static org.assertj.core.api.Assertions.assertThat;

class QueryTrailingSpaceSearchTest extends BaseTesterQuery {

    @BeforeEach
    void setup(@TempDir Path dataDirectory) throws IOException {
        setDefaultAnalyzerConfig();
        setUpES(dataDirectory);
    }

    @Test
    void trailingSpaceSwitchesToFullNameSearch() {
        var docs = new ArrayList<PhotonDoc>();
        for (int i = 0; i < 20; i++) {
            docs.add(createDoc("name", "Bodstad" + i).importance(1.0 - i * 0.01));
        }
        docs.add(createDoc("name", "Bø").importance(0.1));
        setupDocs(docs.toArray(new PhotonDoc[0]));

        var withSpace = search("bo ").stream()
                .map(r -> r.getLocalised("name", "default"))
                .toList();

        assertThat(withSpace).contains("Bø");
        assertThat(withSpace).doesNotContain("Bodstad0");
    }

    @Test
    void trailingSpaceSkipsPrefixMatchesInFullQuery() {
        var docs = new ArrayList<PhotonDoc>();
        for (int i = 0; i < 20; i++) {
            docs.add(createDoc("name", "Ab1ctown" + i).importance(1.0 - i * 0.01));
        }
        docs.add(createDoc("name", "Ab1c").importance(0.1));
        setupDocs(docs.toArray(new PhotonDoc[0]));

        var withSpace = search("ab1c ").stream()
                .map(r -> r.getLocalised("name", "default"))
                .toList();

        assertThat(withSpace).contains("Ab1c");
        assertThat(withSpace).doesNotContain("Ab1ctown0");
    }
}
