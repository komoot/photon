package de.komoot.photon.api;

import de.komoot.photon.App;
import de.komoot.photon.PhotonDoc;
import de.komoot.photon.nominatim.model.AddressType;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Date;

/**
 * Databases imported with older versions of Photon have no index on
 * the OSM ID and must not offer the lookup API.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public class ApiLookupDisabledTest extends ApiBaseTester {

    @BeforeAll
    void setUp(@TempDir Path dataDirectory) throws Exception {
        getProperties().setImportDate(new Date());
        setUpES(dataDirectory);

        setupDocs(new PhotonDoc()
                .placeId("1000").osmType("N").osmId(1).tagKey("place").tagValue("city")
                .importance(0.6).addressType(AddressType.CITY)
                .centroid(makePoint(13.38886, 52.51704))
                .names(makeDocNames("name", "berlin")));

        getProperties().setSupportOsmIdLookup(false);
        getServer().saveToDatabase(getProperties());

        startAPI();
    }

    @AfterAll
    @Override
    public void tearDown() {
        App.shutdown();
        shutdownES();
    }

    @Test
    void testLookupNotAvailable() {
        assertHttpResponseCode("/lookup?ids=N1", 404);
    }
}
